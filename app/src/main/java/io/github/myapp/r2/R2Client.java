package io.github.myapp.r2;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * S3 兼容存储客户端：列举桶、列举目录、上传/删除文件、读取 MP3 内嵌封面。
 *
 * <p>使用 path-style URL（{@code https://<host>/<bucket>/<key>}），Cloudflare R2 的账号级端点
 * 只支持这种形式。
 *
 * <p>用 {@link HttpURLConnection} 而不是第三方 HTTP 客户端：主项目不引入新依赖，
 * AIDE 离线打包只认本地 jar，自己实现请求最稳妥。
 */
public final class R2Client {

    private static final int MAX_KEYS = 1000;
    private static final int COPY_BUFFER_SIZE = 8192;

    /**
     * 读封面时只取文件开头这么多字节。
     *
     * <p>生成 MP3 时 APIC 帧放在标签最前面（封面 30KB 左右），
     * 所以一次 64KB 的 Range 请求就足够拿到完整封面，不必先把整份标签读下来。
     */
    private static final int COVER_PREFIX_BYTES = 64 * 1024;

    /** 异常标签的兜底上限：前缀里没找到封面时，最多再按标签长度读这么多。 */
    private static final int MAX_TAG_BYTES = 4 * 1024 * 1024;

    private final R2Credentials credentials;

    public R2Client(R2Credentials credentials) {
        this.credentials = credentials;
    }

    public R2Credentials getCredentials() {
        return credentials;
    }

    /**
     * 列出账号下的所有桶，界面把它们显示成"硬盘"。
     *
     * @return 桶列表
     * @throws R2Exception 端点不支持列举桶，或网络/鉴权失败
     */
    public List<R2Item> listBuckets() {
        HttpURLConnection conn = null;
        try {
            conn = openSigned("GET", "/", "", S3Signer.emptyPayloadHash());
            checkStatus(conn, "获取桶列表失败");
            Document document = parseXml(conn.getInputStream());
            List<R2Item> buckets = new ArrayList<>();
            NodeList names = document.getElementsByTagName("Name");
            for (int i = 0; i < names.getLength(); i++) {
                String name = textOf(names.item(i));
                if (!name.isEmpty()) {
                    buckets.add(new R2Item(name, name, R2Item.Kind.DISK, 0L, ""));
                }
            }
            return buckets;
        } catch (IOException e) {
            throw new R2Exception("获取桶列表失败，请检查网络与地址", e);
        } finally {
            closeQuietly(conn);
        }
    }

    /**
     * 列举某个目录下的一层内容。
     *
     * @param bucket 桶名
     * @param prefix 目录前缀，空串表示桶根
     * @param token  上一页返回的 continuation token，空串表示首页
     * @return 目录内容
     * @throws R2Exception 网络或解析失败
     */
    public R2Listing listObjects(String bucket, String prefix, String token) {
        return listObjects(bucket, prefix, token, true);
    }

    /**
     * 列举目录下内容，可选择是否按层级折叠。
     *
     * @param bucket           桶名
     * @param prefix           目录前缀，空串表示桶根
     * @param token            上一页返回的 continuation token，空串表示首页
     * @param isHierarchical   true 表示按 "/" 折叠只返回一层；false 表示递归返回全部对象
     * @return 目录内容
     * @throws R2Exception 网络或解析失败
     */
    public R2Listing listObjects(String bucket, String prefix, String token,
                                 boolean isHierarchical) {
        Map<String, String> query = new LinkedHashMap<>();
        if (isHierarchical) {
            query.put("delimiter", "/");
        }
        query.put("list-type", "2");
        query.put("max-keys", String.valueOf(MAX_KEYS));
        if (!prefix.isEmpty()) {
            query.put("prefix", prefix);
        }
        if (!token.isEmpty()) {
            query.put("continuation-token", token);
        }
        String canonicalQuery = canonicalQueryString(query);
        HttpURLConnection conn = null;
        boolean reusable = false;
        try {
            conn = openSigned("GET", encodePath("/" + bucket), canonicalQuery,
                    S3Signer.emptyPayloadHash());
            checkStatus(conn, "读取目录失败");
            try (InputStream body = conn.getInputStream()) {
                R2Listing listing = parseListing(body, prefix);
                reusable = true;
                return listing;
            }
        } catch (IOException e) {
            throw new R2Exception("读取目录失败，请检查网络与地址", e);
        } finally {
            if (!reusable) closeQuietly(conn);
        }
    }

    /**
     * 上传本地文件到指定对象键。
     *
     * @param bucket     桶名
     * @param objectKey  目标对象键（相对桶根）
     * @param sourceFile 待上传的本地文件
     * @throws R2Exception 网络失败或服务端拒绝
     */
    public void uploadFile(String bucket, String objectKey, File sourceFile) {
        uploadFile(bucket, objectKey, sourceFile, null);
    }

    /**
     * 上传本地文件，并回报进度。
     *
     * @param bucket     桶名
     * @param objectKey  目标对象键（相对桶根）
     * @param sourceFile 待上传的本地文件
     * @param listener   进度回调，可为 null
     * @throws R2Exception 网络失败或服务端拒绝
     */
    public void uploadFile(String bucket, String objectKey, File sourceFile,
                           ProgressListener listener) {
        String payloadHash = sha256OfFile(sourceFile);
        HttpURLConnection conn = null;
        try {
            conn = openSigned("PUT", "/" + bucket + "/" + encodePath(objectKey), "",
                    payloadHash);
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(sourceFile.length());
            conn.setRequestProperty("Content-Type", "application/octet-stream");
            writeFile(conn.getOutputStream(), sourceFile, listener);
            checkStatus(conn, "上传失败");
        } catch (IOException e) {
            throw new R2Exception("上传失败，请检查网络与地址", e);
        } finally {
            closeQuietly(conn);
        }
    }

    /** 把文件内容写入请求体，按块汇报进度；最后关闭输出流以触发响应。 */
    private static void writeFile(OutputStream output, File sourceFile,
                                  ProgressListener listener) throws IOException {
        long total = sourceFile.length();
        long done = 0;
        int lastPercent = -1;
        try (InputStream input = new FileInputStream(sourceFile)) {
            byte[] buffer = new byte[COPY_BUFFER_SIZE];
            int read;
            while ((read = input.read(buffer)) != -1) {
                output.write(buffer, 0, read);
                done += read;
                int percent = total > 0 ? (int) (done * 100L / total) : 0;
                if (listener != null && percent != lastPercent) {
                    lastPercent = percent;
                    listener.onProgress(done, total);
                }
            }
        } finally {
            output.flush();
            output.close();
        }
    }

    /**
     * 删除一个对象。
     *
     * @param bucket    桶名
     * @param objectKey 目标对象键（相对桶根）
     * @throws R2Exception 网络失败或服务端拒绝
     */
    public void deleteObject(String bucket, String objectKey) {
        HttpURLConnection conn = null;
        try {
            conn = openSigned("DELETE", "/" + bucket + "/" + encodePath(objectKey), "",
                    S3Signer.emptyPayloadHash());
            checkStatus(conn, "删除失败");
        } catch (IOException e) {
            throw new R2Exception("删除失败，请检查网络与地址", e);
        } finally {
            closeQuietly(conn);
        }
    }

    /**
     * 复制一个对象到新位置（CopyObject）。
     *
     * <p>S3/R2 没有原子「移动」，重命名与剪切都是「复制到新 key 再删旧 key」。
     * {@code x-amz-copy-source} 必须参与签名，否则服务端报 SignatureDoesNotMatch。
     *
     * @param sourceBucket 源桶
     * @param sourceKey    源对象键
     * @param targetBucket 目标桶
     * @param targetKey    目标对象键
     * @throws R2Exception 网络失败或服务端拒绝
     */
    public void copyObject(String sourceBucket, String sourceKey,
                           String targetBucket, String targetKey) {
        String copySource = "/" + sourceBucket + "/" + encodePath(sourceKey);
        Map<String, String> extra = new java.util.LinkedHashMap<>();
        extra.put("x-amz-copy-source", encodeCopySource(copySource));
        HttpURLConnection conn = null;
        try {
            conn = openSigned("PUT", "/" + targetBucket + "/" + encodePath(targetKey), "",
                    S3Signer.emptyPayloadHash(), extra);
            checkStatus(conn, "复制失败");
        } catch (IOException e) {
            throw new R2Exception("复制失败，请检查网络与地址", e);
        } finally {
            closeQuietly(conn);
        }
    }

    /**
     * 移动一个对象：复制到新 key，成功后再删掉旧 key。
     *
     * <p>顺序不能反：先删再复制，一旦复制失败数据就没了。
     *
     * @param sourceBucket 源桶
     * @param sourceKey    源对象键
     * @param targetBucket 目标桶
     * @param targetKey    目标对象键
     * @throws R2Exception 网络失败或服务端拒绝
     */
    public void moveObject(String sourceBucket, String sourceKey,
                           String targetBucket, String targetKey) {
        if (sourceBucket.equals(targetBucket) && sourceKey.equals(targetKey)) {
            return;
        }
        copyObject(sourceBucket, sourceKey, targetBucket, targetKey);
        deleteObject(sourceBucket, sourceKey);
    }

    /**
     * 递归移动一个文件夹：把该前缀下所有对象复制到新前缀，再删掉旧前缀。
     *
     * @param sourceBucket 源桶
     * @param sourcePrefix 源目录前缀（以 / 结尾）
     * @param targetBucket 目标桶
     * @param targetPrefix 目标目录前缀（以 / 结尾）
     * @throws R2Exception 网络失败或服务端拒绝
     */
    public void moveFolder(String sourceBucket, String sourcePrefix,
                           String targetBucket, String targetPrefix) {
        if (sourceBucket.equals(targetBucket) && sourcePrefix.equals(targetPrefix)) {
            return;
        }
        if (targetPrefix.startsWith(sourcePrefix)) {
            throw new R2Exception("不能把文件夹移动到自己里面");
        }
        String token = "";
        while (true) {
            // 不按层级折叠，才能拿到该前缀下全部嵌套对象
            R2Listing listing = listObjects(sourceBucket, sourcePrefix, token, false);
            for (R2Item item : listing.getItems()) {
                if (item.isFolder()) {
                    continue;
                }
                String relative = item.getKey().substring(sourcePrefix.length());
                String newKey = targetPrefix + relative;
                copyObject(sourceBucket, item.getKey(), targetBucket, newKey);
                deleteObject(sourceBucket, item.getKey());
            }
            if (!listing.hasMore()) {
                return;
            }
            token = listing.getNextContinuationToken();
        }
    }

    /** 对 x-amz-copy-source 的值做 URL 编码：保留开头的 /，其余按路径段编码。 */
    private static String encodeCopySource(String path) {
        return encodePath(path);
    }

    /**
     * 递归删除一个文件夹下的全部对象。
     *
     * <p>S3 没有真正的目录，删除文件夹等于逐个删除该前缀下的对象。
     *
     * @param bucket 桶名
     * @param prefix 目录前缀（以 / 结尾）
     * @return 实际删除的对象数量
     * @throws R2Exception 网络失败或服务端拒绝
     */
    public int deleteFolder(String bucket, String prefix) {
        String token = "";
        int deleted = 0;
        while (true) {
            // 不按层级折叠，才能拿到该前缀下的全部嵌套对象
            R2Listing listing = listObjects(bucket, prefix, token, false);
            List<R2Item> files = new ArrayList<>();
            for (R2Item item : listing.getItems()) {
                if (!item.isFolder()) {
                    files.add(item);
                }
            }
            for (R2Item file : files) {
                deleteObject(bucket, file.getKey());
                deleted++;
            }
            if (!listing.hasMore()) {
                return deleted;
            }
            token = listing.getNextContinuationToken();
        }
    }

    // ======================= 封面读取 =======================

    /**
     * 读取 MP3 文件内嵌封面。
     *
     * <p>导出时 APIC 帧已被移到 ID3 标签的最前面，所以先读文件开头 64KB 就够；
     * 只有前缀里找不到 APIC（外部工具生成、封面在后面的老文件）才按标签总长再读一次。
     *
     * @param bucket    桶名
     * @param objectKey 对象键
     * @return 封面图片字节；不是 MP3、没有封面或封面过大时返回 null
     * @throws R2Exception 网络失败或服务端拒绝
     */
    public byte[] fetchId3Cover(String bucket, String objectKey) {
        byte[] prefix = readRange(bucket, objectKey, 0, COVER_PREFIX_BYTES - 1);
        byte[] cover = Id3CoverParser.extractCover(prefix);
        if (cover != null) {
            return cover;
        }
        int tagTotal = Id3CoverParser.tagTotalLength(prefix);
        if (tagTotal <= 0 || tagTotal > MAX_TAG_BYTES || tagTotal <= prefix.length) {
            return null;
        }
        byte[] tag = readRange(bucket, objectKey, 0, tagTotal - 1);
        return Id3CoverParser.extractCover(tag);
    }

    /**
     * 读取 MP3 文件在 ID3 标签里写的总时长（TLEN 帧，毫秒）。
     *
     * <p>与封面一样只读文件开头的前缀：导出时 APIC 在最前，TLEN 随文本帧紧跟
     * 在封面之后，64KB 足以覆盖。前缀里找不到 TLEN 时返回 -1。
     *
     * @param bucket    桶名
     * @param objectKey 对象键
     * @return 时长毫秒数；没有 TLEN 或不是 MP3 时返回 -1
     * @throws R2Exception 网络失败或服务端拒绝
     */
    public long fetchId3Duration(String bucket, String objectKey) {
        byte[] prefix = readRange(bucket, objectKey, 0, COVER_PREFIX_BYTES - 1);
        long ms = Id3CoverParser.extractDurationMs(prefix);
        if (ms > 0) {
            return ms;
        }
        int tagTotal = Id3CoverParser.tagTotalLength(prefix);
        if (tagTotal <= 0 || tagTotal > MAX_TAG_BYTES || tagTotal <= prefix.length) {
            return -1;
        }
        byte[] tag = readRange(bucket, objectKey, 0, tagTotal - 1);
        return Id3CoverParser.extractDurationMs(tag);
    }

    /** 用 Range 请求读取对象的一段字节（闭区间）。 */
    private byte[] readRange(String bucket, String objectKey, long start, long endInclusive) {
        HttpURLConnection conn = null;
        try {
            conn = openSigned("GET", "/" + bucket + "/" + encodePath(objectKey), "",
                    S3Signer.emptyPayloadHash());
            conn.setRequestProperty("Range", "bytes=" + start + "-" + endInclusive);
            checkStatus(conn, "读取封面失败");
            return readLimited(conn.getInputStream(), endInclusive - start + 1);
        } catch (IOException e) {
            throw new R2Exception("读取封面失败，请检查网络与地址", e);
        } finally {
            closeQuietly(conn);
        }
    }

    /** 最多读取 limit 字节，服务端忽略 Range 时也不会一口气读完整个文件。 */
    private static byte[] readLimited(InputStream input, long limit) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[COPY_BUFFER_SIZE];
        long remaining = limit;
        try {
            while (remaining > 0) {
                int read = input.read(buffer, 0, (int) Math.min(buffer.length, remaining));
                if (read == -1) {
                    break;
                }
                output.write(buffer, 0, read);
                remaining -= read;
            }
        } finally {
            input.close();
        }
        return output.toByteArray();
    }

    // ======================= HTTP 细节 =======================

    /**
     * 构造并打开一个已签名的请求。
     *
     * @param method       HTTP 方法
     * @param encodedPath  **已编码**的路径，参与签名并原样放进 URL
     * @param canonicalQuery 规范化后的查询串
     * @param payloadHash  请求体摘要
     */
    private HttpURLConnection openSigned(String method, String encodedPath,
                                         String canonicalQuery, String payloadHash)
            throws IOException {
        return openSigned(method, encodedPath, canonicalQuery, payloadHash, null);
    }

    /**
     * 同上，可附加参与签名的额外请求头（如 CopyObject 的 x-amz-copy-source）。
     */
    private HttpURLConnection openSigned(String method, String encodedPath,
                                         String canonicalQuery, String payloadHash,
                                         Map<String, String> extraHeaders)
            throws IOException {
        String host = credentials.getEndpoint();
        String amzDate = S3Signer.currentAmzDate(new Date());
        S3Signer signer = new S3Signer(credentials.getAccessKey(), credentials.getSecretKey());
        String authorization = signer.sign(
                method, host, encodedPath, canonicalQuery, payloadHash, amzDate, extraHeaders);

        String urlText = "https://" + host + encodedPath
                + (canonicalQuery.isEmpty() ? "" : "?" + canonicalQuery);
        HttpURLConnection conn = (HttpURLConnection) new URL(urlText).openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setRequestProperty("x-amz-date", amzDate);
        conn.setRequestProperty("x-amz-content-sha256", payloadHash);
        if (extraHeaders != null) {
            for (Map.Entry<String, String> e : extraHeaders.entrySet()) {
                conn.setRequestProperty(e.getKey(), e.getValue());
            }
        }
        conn.setRequestProperty("Authorization", authorization);
        return conn;
    }

    /** 响应码不是 2xx 时转成面向用户的失败，带上服务端返回的 Code。 */
    private static void checkStatus(HttpURLConnection conn, String failureMessage) {
        try {
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                String detail = readErrorDetail(conn);
                throw new R2Exception(failureMessage + "（HTTP " + code + "）" + detail);
            }
        } catch (IOException e) {
            throw new R2Exception(failureMessage + "，请检查网络与地址", e);
        }
    }

    /** 读取服务端返回的错误详情，便于用户判断是密钥错还是地址错。 */
    private static String readErrorDetail(HttpURLConnection conn) {
        try (InputStream error = conn.getErrorStream()) {
            if (error == null) {
                return "";
            }
            String text = readAllText(error);
            int codeIndex = text.indexOf("<Code>");
            if (codeIndex < 0) {
                return "";
            }
            int codeEnd = text.indexOf("</Code>", codeIndex);
            return codeEnd < 0 ? "" : "：" + text.substring(codeIndex + 6, codeEnd);
        } catch (IOException e) {
            return "";
        }
    }

    private static String readAllText(InputStream input) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[COPY_BUFFER_SIZE];
        int read;
        while ((read = input.read(chunk)) != -1) {
            buffer.write(chunk, 0, read);
        }
        return new String(buffer.toByteArray(), "UTF-8");
    }

    private static void closeQuietly(HttpURLConnection conn) {
        if (conn != null) {
            try {
                conn.disconnect();
            } catch (Throwable ignored) {
                // 断开失败不影响结果
            }
        }
    }

    // ======================= 响应解析 =======================

    /** 把查询参数按 key 排序后拼成 AWS 要求的 canonical query string。 */
    private static String canonicalQueryString(Map<String, String> query) {
        List<String> keys = new ArrayList<>(query.keySet());
        Collections.sort(keys);
        StringBuilder builder = new StringBuilder();
        for (String key : keys) {
            if (builder.length() > 0) {
                builder.append('&');
            }
            builder.append(urlEncodeQueryValue(key)).append('=').append(urlEncodeQueryValue(query.get(key)));
        }
        return builder.toString();
    }

    /** 解析 ListBucketResult，拆出文件夹与文件。 */
    private static R2Listing parseListing(InputStream body, String prefix) {
        Document document = parseXml(body);
        List<R2Item> folders = new ArrayList<>();
        List<R2Item> files = new ArrayList<>();
        collectFolders(document, prefix, folders);
        collectFiles(document, files);
        Collections.sort(folders, BY_FOLDER_THEN_NAME);
        Collections.sort(files, BY_FILE_THEN_NAME);
        List<R2Item> items = new ArrayList<>(folders);
        items.addAll(files);
        return new R2Listing(items, readText(document, "NextContinuationToken"));
    }

    private static void collectFolders(Document document, String prefix, List<R2Item> folders) {
        NodeList prefixes = document.getElementsByTagName("CommonPrefixes");
        for (int i = 0; i < prefixes.getLength(); i++) {
            Element prefixElement = (Element) prefixes.item(i);
            String fullPrefix = readText(prefixElement, "Prefix");
            if (fullPrefix.isEmpty()) {
                continue;
            }
            String name = fullPrefix.substring(Math.min(prefix.length(), fullPrefix.length()));
            while (name.endsWith("/")) {
                name = name.substring(0, name.length() - 1);
            }
            if (!name.isEmpty()) {
                folders.add(new R2Item(name, fullPrefix, R2Item.Kind.FOLDER, 0L, ""));
            }
        }
    }

    private static void collectFiles(Document document, List<R2Item> files) {
        NodeList contents = document.getElementsByTagName("Contents");
        for (int i = 0; i < contents.getLength(); i++) {
            Element content = (Element) contents.item(i);
            String key = readText(content, "Key");
            if (key.isEmpty() || key.endsWith("/")) {
                continue;
            }
            String name = key.substring(key.lastIndexOf('/') + 1);
            long size = parseLong(readText(content, "Size"));
            String modified = readText(content, "LastModified");
            files.add(new R2Item(name, key, R2Item.Kind.FILE, size, modified));
        }
    }

    private static long parseLong(String value) {
        try {
            return value.isEmpty() ? 0L : Long.parseLong(value);
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    private static Document parseXml(InputStream body) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(false);
            DocumentBuilder builder = factory.newDocumentBuilder();
            return builder.parse(body);
        } catch (Exception e) {
            throw new R2Exception("服务器返回的数据无法解析", e);
        }
    }

    /** 读取第一个同名标签的文本。 */
    private static String readText(Element parent, String tagName) {
        NodeList nodes = parent.getElementsByTagName(tagName);
        if (nodes.getLength() == 0) {
            return "";
        }
        return textOf(nodes.item(0));
    }

    private static String readText(Document document, String tagName) {
        NodeList nodes = document.getElementsByTagName(tagName);
        if (nodes.getLength() == 0) {
            return "";
        }
        return textOf(nodes.item(0));
    }

    private static String textOf(Node node) {
        String text = node.getTextContent();
        return text == null ? "" : text.trim();
    }

    // ======================= 哈希与编码 =======================

    /**
     * 计算文件内容的 SHA-256，签名要求与实际发送的字节一致。
     */
    static String sha256OfFile(File file) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[COPY_BUFFER_SIZE];
            try (InputStream input = new FileInputStream(file)) {
                int read;
                while ((read = input.read(buffer)) != -1) {
                    digest.update(buffer, 0, read);
                }
            }
            return S3Signer.toHex(digest.digest());
        } catch (IOException e) {
            throw new R2Exception("读取待上传文件失败", e);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new R2Exception("当前环境不支持 SHA-256", e);
        }
    }

    /** 路径按段编码：斜杠保留，其余字符做 RFC 3986 编码。 */
    static String encodePath(String path) {
        String[] segments = path.split("/", -1);
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < segments.length; i++) {
            if (i > 0) {
                builder.append('/');
            }
            builder.append(urlEncodePathSegment(segments[i]));
        }
        return builder.toString();
    }

    /**
     * 路径段编码：斜杠由调用方按段切分保留，其余字符做 RFC 3986 编码。
     */
    private static String urlEncodePathSegment(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8")
                .replace("+", "%20")
                .replace("*", "%2A");
        } catch (IOException e) {
            throw new R2Exception("编码失败", e);
        }
    }

    /**
     * 查询参数编码：斜杠也必须编码成 %2F，与路径段的规则不同。
     */
    private static String urlEncodeQueryValue(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8")
                .replace("+", "%20")
                .replace("*", "%2A");
        } catch (IOException e) {
            throw new R2Exception("编码失败", e);
        }
    }

    /** 文件夹在前、同类按名称排序。 */
    static final Comparator<R2Item> BY_FOLDER_THEN_NAME = new Comparator<R2Item>() {
        @Override
        public int compare(R2Item left, R2Item right) {
            if (left.isFolder() != right.isFolder()) {
                return left.isFolder() ? -1 : 1;
            }
            return left.getName().compareToIgnoreCase(right.getName());
        }
    };

    /** 文件按名称排序。 */
    static final Comparator<R2Item> BY_FILE_THEN_NAME = new Comparator<R2Item>() {
        @Override
        public int compare(R2Item left, R2Item right) {
            return left.getName().compareToIgnoreCase(right.getName());
        }
    };

    /** 上传进度回调，后台线程执行。 */
    public interface ProgressListener {
        void onProgress(long bytesDone, long bytesTotal);
    }
}


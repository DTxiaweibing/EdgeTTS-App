package io.github.myapp;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;

/**
 * 映射表云端同步（Supabase）。
 *
 * 设计要点：
 *  - 只存映射表内容和原文，不传音频；音频指纹（mp3 MD5）作为配对键。
 *  - 使用 Supabase 匿名登录拿 JWT，RLS 按 auth.uid() 隔离，各设备互相看不到。
 *  - 所有网络操作都在调用方给的线程里同步执行，失败只记日志，绝不抛给 UI。
 *
 * 云端表结构：
 *   tts_maps(id, user_id, audio_md5, audio_name, text_len, original, map_data, created_at)
 */
class MapCloud {

    // ====== 项目配置（anon key 是公开的，安全靠 RLS）======
    private static final String BASE = "https://flfvmhticfqqfwpnrvdg.supabase.co";
    private static final String ANON =
        "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6ImZsZnZtaHRpY2ZxcWZ3cG5ydmRnIiwicm9sZSI6ImFub24iLCJpYXQiOjE3OTYyNjQwMzMsImV4cCI6MjExMTg0MDAzM30.XAKMsWV6sRb4VAx6ql8VcoEFJt5WPOScetQVlSf3oDo";

    private static final String PREFS = "tts_cloud";
    private static final String K_JWT = "jwt";
    private static final String K_UID = "uid";
    private static final String K_EXP = "exp";

    /** 日志回调，由 MainActivity 注入。 */
    interface Log { void log(String level, String msg); }
    private static Log logger;

    static void setLogger(Log l) { logger = l; }

    private static void log(String lv, String m) {
        if (logger != null) logger.log(lv, m);
    }

    // ======================= 登录 =======================

    /**
     * 确保有一个有效的匿名 JWT。已有且未过期就直接复用。
     * @return JWT，失败返回 null
     */
    static String ensureToken(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String jwt = sp.getString(K_JWT, null);
        long exp = sp.getLong(K_EXP, 0);
        // 提前 5 分钟续期
        if (jwt != null && exp > System.currentTimeMillis() / 1000L + 300) {
            return jwt;
        }
        try {
            HttpResp r = post(BASE + "/auth/v1/signup", "{}", null, ANON);
            if (r.code != 200 && r.code != 201) {
                log("WARN", "云端登录失败 HTTP " + r.code);
                return null;
            }
            String tok = jsonStr(r.body, "access_token");
            String uid = jsonStr(r.body, "id");
            if (tok == null) {
                log("WARN", "云端登录没拿到 token");
                return null;
            }
            long newExp = jwtExp(tok);
            sp.edit().putString(K_JWT, tok)
                     .putString(K_UID, uid)
                     .putLong(K_EXP, newExp).apply();
            log("INFO", "云端已登录（匿名），uid=" + (uid == null ? "?" : uid));
            return tok;
        } catch (Throwable t) {
            log("WARN", "云端登录异常: " + t.getMessage());
            return null;
        }
    }

    /** 从 JWT 里读出 exp（不验签，只用来判断过期）。 */
    private static long jwtExp(String jwt) {
        try {
            String[] parts = jwt.split("\\.");
            if (parts.length < 2) return 0;
            String payload = dec64(parts[1]);
            String e = jsonNum(payload, "exp");
            return e == null ? 0 : Long.parseLong(e);
        } catch (Throwable t) {
            return 0;
        }
    }

    // ======================= 上传 =======================

    /**
     * 上传（或覆盖）一份映射表。
     * @param audioMd5 mp3 的 MD5，作为配对键
     */
    static boolean upload(Context ctx, String audioMd5, String audioName,
                          int textLen, String original, String mapData) {
        if (audioMd5 == null || audioMd5.length() == 0) return false;
        String tok = ensureToken(ctx);
        if (tok == null) return false;
        try {
            // 先删同 md5 的旧记录，再插入（等价 upsert，避免依赖 on_conflict 参数）
            delete(ctx, audioMd5, false);

            org.json.JSONObject o = new org.json.JSONObject();
            o.put("audio_md5", audioMd5);
            o.put("audio_name", audioName == null ? "" : audioName);
            o.put("text_len", textLen);
            o.put("original", original == null ? "" : original);
            o.put("map_data", mapData == null ? "" : mapData);

            HttpResp r = post(BASE + "/rest/v1/tts_maps", o.toString(), tok, ANON);
            if (r.code == 200 || r.code == 201) {
                log("INFO", "映射表已上传云端：" + audioName + "（" + textLen + " 字）");
                return true;
            }
            log("WARN", "上传映射表失败 HTTP " + r.code + " " + trim(r.body));
            return false;
        } catch (Throwable t) {
            log("WARN", "上传映射表异常: " + t.getMessage());
            return false;
        }
    }

    // ======================= 下载 =======================

    /** 云端查到的记录。 */
    static class Found {
        String audioMd5;
        String audioName;
        int textLen;
        String original;
        String mapData;
    }

    /**
     * 按音频指纹查云端，命中返回记录，否则 null。
     */
    static Found fetch(Context ctx, String audioMd5) {
        if (audioMd5 == null || audioMd5.length() == 0) return null;
        String tok = ensureToken(ctx);
        if (tok == null) return null;
        try {
            String q = BASE + "/rest/v1/tts_maps?audio_md5=eq."
                + URLEncoder.encode(audioMd5, "UTF-8") + "&select=*";
            HttpResp r = get(q, tok, ANON);
            if (r.code != 200) {
                log("WARN", "查云端映射表失败 HTTP " + r.code);
                return null;
            }
            if (r.body == null || r.body.trim().equals("[]")) return null;
            Found f = new Found();
            f.audioMd5   = jsonStr(r.body, "audio_md5");
            f.audioName  = jsonStr(r.body, "audio_name");
            String tl    = jsonNum(r.body, "text_len");
            f.textLen    = tl == null ? 0 : Integer.parseInt(tl);
            f.original   = jsonStr(r.body, "original");
            f.mapData    = jsonStr(r.body, "map_data");
            return f;
        } catch (Throwable t) {
            log("WARN", "查云端映射表异常: " + t.getMessage());
            return null;
        }
    }

    // ======================= 删除 =======================

    /** 删除云端记录。 */
    static boolean delete(Context ctx, String audioMd5, boolean needLog) {
        String tok = ensureToken(ctx);
        if (tok == null) return false;
        try {
            String q = BASE + "/rest/v1/tts_maps?audio_md5=eq."
                + URLEncoder.encode(audioMd5, "UTF-8");
            HttpResp r = request("DELETE", q, null, tok, ANON);
            if (r.code == 200 || r.code == 204) {
                if (needLog) log("INFO", "云端映射表已删除：" + audioMd5);
                return true;
            }
            if (needLog) log("WARN", "删除云端映射表失败 HTTP " + r.code);
            return false;
        } catch (Throwable t) {
            if (needLog) log("WARN", "删除云端映射表异常: " + t.getMessage());
            return false;
        }
    }

    // ======================= 工具 =======================

    /** 计算文件 MD5（音频指纹）。 */
    static String fileMd5(File f) {
        if (f == null || !f.exists()) return null;
        InputStream in = null;
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            in = new FileInputStream(f);
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            byte[] d = md.digest();
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format(java.util.Locale.US, "%02x", b));
            return sb.toString();
        } catch (Throwable t) {
            log("WARN", "计算音频指纹失败: " + t.getMessage());
            return null;
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
        }
    }

    /** 读映射表文件的内容。 */
    static String readFile(File f) {
        if (f == null || !f.exists()) return null;
        java.io.BufferedReader br = null;
        try {
            br = new java.io.BufferedReader(new InputStreamReader(
                new FileInputStream(f), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
            return sb.toString();
        } catch (Throwable t) {
            log("WARN", "读映射表失败: " + t.getMessage());
            return null;
        } finally {
            if (br != null) try { br.close(); } catch (Throwable ignored) {}
        }
    }

    /** 把内容写到文件。 */
    static boolean writeFile(File f, String content) {
        java.io.FileOutputStream fos = null;
        try {
            fos = new java.io.FileOutputStream(f);
            fos.write(content.getBytes("UTF-8"));
            fos.flush();
            return true;
        } catch (Throwable t) {
            log("WARN", "写映射表失败: " + t.getMessage());
            return false;
        } finally {
            if (fos != null) try { fos.close(); } catch (Throwable ignored) {}
        }
    }

    // ---- HTTP 基础 ----

    private static class HttpResp {
        int code;
        String body;
        HttpResp(int c, String b) { code = c; body = b; }
    }

    private static HttpResp post(String url, String json, String jwt, String apikey)
            throws Exception {
        return request("POST", url, json, jwt, apikey);
    }

    private static HttpResp get(String url, String jwt, String apikey) throws Exception {
        return request("GET", url, null, jwt, apikey);
    }

    private static HttpResp request(String method, String urlStr, String body,
                                    String jwt, String apikey) throws Exception {
        HttpURLConnection c = null;
        try {
            URL u = new URL(urlStr);
            c = (HttpURLConnection) u.openConnection();
            c.setRequestMethod(method);
            c.setConnectTimeout(12000);
            c.setReadTimeout(20000);
            c.setRequestProperty("apikey", apikey);
            c.setRequestProperty("Content-Type", "application/json");
            if (jwt != null) c.setRequestProperty("Authorization", "Bearer " + jwt);
            if (body != null) {
                c.setDoOutput(true);
                OutputStream os = c.getOutputStream();
                os.write(body.getBytes("UTF-8"));
                os.flush();
                os.close();
            }
            int code = c.getResponseCode();
            InputStream is = (code >= 200 && code < 300) ? c.getInputStream() : c.getErrorStream();
            StringBuilder sb = new StringBuilder();
            if (is != null) {
                BufferedReader br = new BufferedReader(new InputStreamReader(is, "UTF-8"));
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
                br.close();
            }
            return new HttpResp(code, sb.toString());
        } finally {
            if (c != null) try { c.disconnect(); } catch (Throwable ignored) {}
        }
    }

    // ---- 极简 JSON 取值（不引入额外依赖）----

    private static String jsonStr(String json, String key) {
        if (json == null) return null;
        String pat = "\"" + key + "\":";
        int i = json.indexOf(pat);
        if (i < 0) return null;
        int p = i + pat.length();
        while (p < json.length() && Character.isWhitespace(json.charAt(p))) p++;
        if (p >= json.length() || json.charAt(p) != '"') return null;
        p++;
        StringBuilder sb = new StringBuilder();
        while (p < json.length()) {
            char ch = json.charAt(p);
            if (ch == '\\') {
                p++;
                if (p >= json.length()) break;
                char e = json.charAt(p);
                switch (e) {
                    case 'n': sb.append('\n'); break;
                    case 't': sb.append('\t'); break;
                    case 'r': sb.append('\r'); break;
                    case '"': sb.append('"'); break;
                    case '\\': sb.append('\\'); break;
                    case 'u':
                        if (p + 4 < json.length()) {
                            sb.append((char) Integer.parseInt(json.substring(p + 1, p + 5), 16));
                            p += 4;
                        }
                        break;
                    default: sb.append(e);
                }
                p++;
            } else if (ch == '"') {
                return sb.toString();
            } else {
                sb.append(ch);
                p++;
            }
        }
        return sb.toString();
    }

    private static String jsonNum(String json, String key) {
        if (json == null) return null;
        String pat = "\"" + key + "\":";
        int i = json.indexOf(pat);
        if (i < 0) return null;
        int p = i + pat.length();
        while (p < json.length() && Character.isWhitespace(json.charAt(p))) p++;
        int s = p;
        while (p < json.length()) {
            char ch = json.charAt(p);
            if (ch == '-' || ch == '.' || (ch >= '0' && ch <= '9') || ch == 'e' || ch == 'E' || ch == '+') {
                p++;
            } else break;
        }
        return p > s ? json.substring(s, p) : null;
    }

    private static String dec64(String s) {
        try {
            byte[] d = android.util.Base64.decode(s, android.util.Base64.URL_SAFE
                | android.util.Base64.NO_PADDING | android.util.Base64.NO_WRAP);
            return new String(d, "UTF-8");
        } catch (Throwable t) {
            return "";
        }
    }

    private static String trim(String s) {
        if (s == null) return "";
        return s.length() > 160 ? s.substring(0, 160) + "…" : s;
    }
}

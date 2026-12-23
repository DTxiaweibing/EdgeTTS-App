package io.github.myapp.r2;

import java.util.ArrayList;
import java.util.List;

/** 整桶列举与媒体文件扫描。 */
public final class RadioBucketScanner {

    private RadioBucketScanner() {
    }

    public static ScanResult scan(R2Client client, String selected) {
        List<String> names = listBucketNames(client);
        String bucket = (selected == null || selected.isEmpty()) ? first(names) : selected;
        List<R2Item> items = (bucket == null || bucket.isEmpty())
                ? new ArrayList<>() : listMedia(client, bucket);
        return new ScanResult(names, bucket == null ? "" : bucket, items);
    }

    public static List<String> listBucketNames(R2Client client) {
        List<String> names = new ArrayList<>();
        for (R2Item bucket : client.listBuckets()) {
            if (bucket.isDisk()) names.add(bucket.getName());
        }
        return names;
    }

    public static List<R2Item> listMedia(R2Client client, String bucket) {
        List<R2Item> items = new ArrayList<>();
        if (client == null || bucket == null || bucket.isEmpty()) return items;
        String token = "";
        do {
            R2Listing listing = client.listObjects(bucket, "", token, false);
            for (R2Item item : listing.getItems()) {
                if (item == null || item.isFolder()) continue;
                String key = item.getKey();
                if (key != null && (key.endsWith(".mp3") || key.endsWith(".mp4"))) items.add(item);
            }
            token = listing.hasMore() ? listing.getNextContinuationToken() : "";
        } while (token != null && !token.isEmpty());
        return items;
    }

    private static String first(List<String> names) {
        return names.isEmpty() ? "" : names.get(0);
    }

    public static final class ScanResult {
        public final List<String> buckets;
        public final String scannedBucket;
        public final List<R2Item> items;

        public ScanResult(List<String> buckets, String scannedBucket, List<R2Item> items) {
            this.buckets = buckets;
            this.scannedBucket = scannedBucket;
            this.items = items;
        }
    }
}

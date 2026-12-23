package io.github.myapp.r2;

public interface MediaSource {
    MediaMeta readMp3(String key, long sizeBytes);

    MediaMeta readMp4(String key, long sizeBytes);
}

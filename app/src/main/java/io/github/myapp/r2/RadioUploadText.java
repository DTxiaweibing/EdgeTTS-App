package io.github.myapp.r2;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** 上传预览摘要与强制切歌确认文案的纯逻辑拼装。 */
final class RadioUploadText {

    private RadioUploadText() {
    }

    static String previewStatus(RadioUploadPreparer.Result prepared) {
        RadioJsonGenerator.Result generated = prepared.getGenerated();
        long total = 0L;
        for (PlaylistItem item : generated.getPlaylist()) {
            if (item != null && item.getDurationSec() > 0) total += item.getDurationSec();
        }
        String summary = "本次快照：" + generated.getPlaylist().size() + " 首，总时长 "
                + formatSec(total) + "；" + modeSummary(prepared);
        if (!generated.getAnomalies().isEmpty()) summary += "\n异常: " + generated.getAnomalies();
        return summary;
    }

    static String forceConfirmMessage(RadioJsonGenerator.Result generated) {
        return "移除当前正在播放的曲目，上传后将强制切到下一首\n"
                + "当前曲目：" + itemKey(generated.getCurrentItem()) + "\n"
                + "已播：" + formatSec(generated.getCurrentPositionSec())
                + "（剩余 " + formatSec(generated.getCurrentRemainingSec()) + "）\n"
                + "下一首：" + itemKey(generated.getNextItem());
    }

    private static String modeSummary(RadioUploadPreparer.Result prepared) {
        RadioJsonGenerator.Result generated = prepared.getGenerated();
        RemoteConfigState previous = prepared.getRemote();
        List<PlaylistItem> oldNorm = previous == null
                ? Collections.<PlaylistItem>emptyList() : RadioPlaylistSnapshot.normalize(previous.getPlaylist());
        if (previous == null || previous.getStartTimestamp() <= 0 || !hasPlayable(oldNorm)) {
            return "按新时间线从当前时间开始";
        }
        if (samePlaylist(oldNorm, generated.getPlaylist())) return "播放列表未变化";
        if (generated.requiresForceConfirm()) {
            return "当前曲目 " + itemKey(generated.getCurrentItem())
                    + " 将被移除，上传需确认强制切到 " + itemKey(generated.getNextItem());
        }
        if (generated.isForceApplied()) {
            return "已确认强制切到下一首 " + itemKey(generated.getNextItem());
        }
        return "保留当前曲目 " + itemKey(generated.getCurrentItem()) + " 的播放位置";
    }

    private static boolean hasPlayable(List<PlaylistItem> playlist) {
        for (PlaylistItem item : playlist) {
            if (item != null && item.getDurationSec() > 0) return true;
        }
        return false;
    }

    private static boolean samePlaylist(List<PlaylistItem> left, List<PlaylistItem> right) {
        if (left.size() != right.size()) return false;
        for (int i = 0; i < left.size(); i++) {
            PlaylistItem a = left.get(i);
            PlaylistItem b = right.get(i);
            if (a == null || b == null) {
                if (a != b) return false;
                continue;
            }
            if (a.getTrack() != b.getTrack() || a.getDurationSec() != b.getDurationSec()
                    || !a.getKey().equals(b.getKey())) return false;
        }
        return true;
    }

    private static String itemKey(PlaylistItem item) {
        return item == null ? "" : item.getKey();
    }

    static String formatSec(long seconds) {
        long s = Math.max(0L, seconds);
        return String.format(Locale.US, "%02d:%02d", s / 60L, s % 60L);
    }
}

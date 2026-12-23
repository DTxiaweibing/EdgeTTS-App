package io.github.myapp.r2;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class RadioTimeline {

    public enum Mode {
        FIRST_OR_EMPTY,
        UNCHANGED,
        KEEP_CURRENT,
        FORCE_REQUIRED,
        FORCE_APPLIED
    }

    public static final class Result {
        private final PlaylistItem item;
        private final int positionSec;
        private final int index;

        public Result(PlaylistItem item, int positionSec, int index) {
            this.item = item;
            this.positionSec = positionSec;
            this.index = index;
        }

        public PlaylistItem getItem() {
            return item;
        }

        public int getPositionSec() {
            return positionSec;
        }

        public int getIndex() {
            return index;
        }
    }

    public static final class Anchor {
        private final Mode mode;
        private final long startTimestamp;
        private final PlaylistItem currentItem;
        private final int currentPositionSec;
        private final int currentRemainingSec;
        private final PlaylistItem nextItem;
        private final boolean requiresForceConfirm;

        public Anchor(Mode mode, long startTimestamp, PlaylistItem currentItem,
                int currentPositionSec, int currentRemainingSec, PlaylistItem nextItem,
                boolean requiresForceConfirm) {
            this.mode = mode;
            this.startTimestamp = startTimestamp;
            this.currentItem = currentItem;
            this.currentPositionSec = currentPositionSec;
            this.currentRemainingSec = currentRemainingSec;
            this.nextItem = nextItem;
            this.requiresForceConfirm = requiresForceConfirm;
        }

        public Mode getMode() {
            return mode;
        }

        public long getStartTimestamp() {
            return startTimestamp;
        }

        public PlaylistItem getCurrentItem() {
            return currentItem;
        }

        public int getCurrentPositionSec() {
            return currentPositionSec;
        }

        public int getCurrentRemainingSec() {
            return currentRemainingSec;
        }

        public PlaylistItem getNextItem() {
            return nextItem;
        }

        public boolean requiresForceConfirm() {
            return requiresForceConfirm;
        }
    }

    private RadioTimeline() {
    }

    public static Result locate(List<PlaylistItem> playlist, long startTimestampSec,
            long nowEpochSec) {
        if (playlist == null || playlist.isEmpty()) {
            return new Result(null, 0, -1);
        }
        long total = totalPositiveDuration(playlist);
        if (total <= 0) {
            return new Result(null, 0, -1);
        }
        long elapsed = nowEpochSec - startTimestampSec;
        if (elapsed < 0) {
            elapsed = 0;
        }
        return locateByOffset(playlist, elapsed % total);
    }

    public static Anchor decide(List<PlaylistItem> oldPlaylist, long oldStartTimestamp,
            List<PlaylistItem> newPlaylist, long uploadNowSec, String forceConfirmedFile) {
        List<PlaylistItem> oldNorm = RadioPlaylistSnapshot.normalize(oldPlaylist);
        List<PlaylistItem> newNorm = RadioPlaylistSnapshot.normalize(newPlaylist);
        if (oldStartTimestamp <= 0 || !hasPlayable(oldNorm)) {
            return firstOrEmpty(newNorm, uploadNowSec);
        }
        if (samePlaylist(oldNorm, newNorm)) {
            return unchanged(oldNorm, oldStartTimestamp, uploadNowSec);
        }
        Result current = locate(oldNorm, oldStartTimestamp, uploadNowSec);
        if (current.getItem() == null) {
            return firstOrEmpty(newNorm, uploadNowSec);
        }
        Map<String, PlaylistItem> newByKey = indexByKey(newNorm);
        PlaylistItem currentInNew = newByKey.get(current.getItem().getKey());
        int position = current.getPositionSec();
        if (currentInNew != null && currentInNew.getDurationSec() > 0
                && position < currentInNew.getDurationSec()) {
            long prefix = prefixSec(newNorm, currentInNew.getKey());
            long start = uploadNowSec - (prefix + position);
            int remaining = currentInNew.getDurationSec() - position;
            return new Anchor(Mode.KEEP_CURRENT, start, currentInNew, position, remaining,
                    null, false);
        }
        return forceAnchor(oldNorm, newNorm, current, uploadNowSec, forceConfirmedFile, newByKey);
    }

    private static long totalPositiveDuration(List<PlaylistItem> playlist) {
        long total = 0;
        for (int i = 0; i < playlist.size(); i++) {
            PlaylistItem item = playlist.get(i);
            if (item != null && item.getDurationSec() > 0) {
                total += item.getDurationSec();
            }
        }
        return total;
    }

    private static Result locateByOffset(List<PlaylistItem> playlist, long offset) {
        long remaining = offset;
        for (int i = 0; i < playlist.size(); i++) {
            PlaylistItem item = playlist.get(i);
            if (item == null || item.getDurationSec() <= 0) {
                continue;
            }
            if (remaining < item.getDurationSec()) {
                return new Result(item, (int) remaining, i);
            }
            remaining -= item.getDurationSec();
        }
        for (int i = 0; i < playlist.size(); i++) {
            PlaylistItem item = playlist.get(i);
            if (item != null && item.getDurationSec() > 0) {
                return new Result(item, 0, i);
            }
        }
        return new Result(null, 0, -1);
    }

    private static boolean hasPlayable(List<PlaylistItem> playlist) {
        for (PlaylistItem item : playlist) {
            if (item.getDurationSec() > 0) {
                return true;
            }
        }
        return false;
    }

    private static boolean samePlaylist(List<PlaylistItem> oldNorm, List<PlaylistItem> newNorm) {
        if (oldNorm.size() != newNorm.size()) {
            return false;
        }
        for (int i = 0; i < oldNorm.size(); i++) {
            PlaylistItem a = oldNorm.get(i);
            PlaylistItem b = newNorm.get(i);
            if (a.getTrack() != b.getTrack()) {
                return false;
            }
            if (!a.getKey().equals(b.getKey())) {
                return false;
            }
            if (a.getDurationSec() != b.getDurationSec()) {
                return false;
            }
        }
        return true;
    }

    private static Anchor firstOrEmpty(List<PlaylistItem> newNorm, long uploadNowSec) {
        Result first = locate(newNorm, uploadNowSec, uploadNowSec);
        PlaylistItem item = first.getItem();
        int remaining = item == null ? 0 : item.getDurationSec() - first.getPositionSec();
        return new Anchor(Mode.FIRST_OR_EMPTY, uploadNowSec, item, first.getPositionSec(),
                remaining, null, false);
    }

    private static Anchor unchanged(List<PlaylistItem> oldNorm, long oldStart,
            long uploadNowSec) {
        Result current = locate(oldNorm, oldStart, uploadNowSec);
        PlaylistItem item = current.getItem();
        int remaining = item == null ? 0 : item.getDurationSec() - current.getPositionSec();
        return new Anchor(Mode.UNCHANGED, oldStart, item, current.getPositionSec(), remaining,
                null, false);
    }

    private static Anchor forceAnchor(List<PlaylistItem> oldNorm, List<PlaylistItem> newNorm,
            Result current, long uploadNowSec, String forceConfirmedFile,
            Map<String, PlaylistItem> newByKey) {
        PlaylistItem oldCurrent = current.getItem();
        int position = current.getPositionSec();
        int remaining = oldCurrent.getDurationSec() - position;
        PlaylistItem next = selectNext(oldNorm, current.getIndex(), newNorm, newByKey);
        boolean confirmed = next != null && oldCurrent.getKey().equals(forceConfirmedFile);
        if (confirmed) {
            long start = uploadNowSec - prefixSec(newNorm, next.getKey());
            return new Anchor(Mode.FORCE_APPLIED, start, oldCurrent, position, remaining, next,
                    false);
        }
        return new Anchor(Mode.FORCE_REQUIRED, 0L, oldCurrent, position, remaining, next, true);
    }

    private static PlaylistItem selectNext(List<PlaylistItem> oldNorm, int currentIndex,
            List<PlaylistItem> newNorm, Map<String, PlaylistItem> newByKey) {
        int size = oldNorm.size();
        for (int step = 1; step <= size; step++) {
            PlaylistItem candidate = oldNorm.get((currentIndex + step) % size);
            PlaylistItem replacement = newByKey.get(candidate.getKey());
            if (replacement != null && replacement.getDurationSec() > 0) {
                return replacement;
            }
        }
        for (PlaylistItem candidate : newNorm) {
            if (candidate.getDurationSec() > 0) {
                return candidate;
            }
        }
        return null;
    }

    private static Map<String, PlaylistItem> indexByKey(List<PlaylistItem> items) {
        Map<String, PlaylistItem> byKey = new LinkedHashMap<>();
        for (PlaylistItem item : items) {
            if (!byKey.containsKey(item.getKey())) {
                byKey.put(item.getKey(), item);
            }
        }
        return byKey;
    }

    private static long prefixSec(List<PlaylistItem> playlist, String key) {
        long prefix = 0;
        for (PlaylistItem item : playlist) {
            if (item.getKey().equals(key)) {
                return prefix;
            }
            if (item.getDurationSec() > 0) {
                prefix += item.getDurationSec();
            }
        }
        return prefix;
    }
}

package local.gamecapture;

import java.util.ArrayList;

// Both encoders use capture time in the monotonic clock domain, including buffered samples.
final class RecordingClock {
    final long origin = System.nanoTime() / 1000;
    private final ArrayList<Long> transitions = new ArrayList<>();

    synchronized void transition() {
        transitions.add(System.nanoTime() / 1000);
    }

    synchronized long presentation(long captureUs) {
        long active = captureUs - origin;
        for (int i = 0; i < transitions.size(); i += 2) {
            long start = transitions.get(i);
            if (captureUs < start) break;
            if (i + 1 == transitions.size() || captureUs < transitions.get(i + 1)) return -1;
            active -= transitions.get(i + 1) - start;
        }
        return Math.max(0, active);
    }
}

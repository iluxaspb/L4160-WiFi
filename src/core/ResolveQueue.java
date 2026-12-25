package local.l4160;

import java.util.ArrayDeque;

/** Confined to the main thread. A cancelled NSD session can still own a pending resolve. */
final class ResolveQueue {
    private final ArrayDeque<Runnable> tasks = new ArrayDeque<>();
    private boolean busy;
    void offer(Runnable job) {
        if (busy) tasks.addLast(job);
        else {
            busy=true;
            job.run();
        }
    }
    // A UI timeout cannot release Android's slot. Only its terminal callback calls done().
    void cancelWaiter(Runnable job) { tasks.remove(job); }
    void done() {
        busy=!tasks.isEmpty();
        if (busy) tasks.removeFirst().run();
    }
}

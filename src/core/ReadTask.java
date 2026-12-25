package local.l4160;

import java.io.Closeable;
import java.io.IOException;

/** Close a discovery or inspection socket even when cancellation beats its creation. */
final class ReadTask {
    private Closeable socket;
    private volatile boolean cancelled;
    synchronized void attach(Closeable value) throws IOException {
        if (cancelled) {
            value.close();
            throw new IOException("Операция остановлена.");
        }
        socket=value;
    }
    synchronized void cancel() {
        if (cancelled) return;
        cancelled=true;
        if (socket!=null) {
            try { socket.close(); } catch (IOException ignored) {}
        }
    }
    // Status changes are delivered on the UI thread only.
    private boolean confirmed;
    void confirm(Runnable show) {
        if (cancelled) return;
        confirmed=true;
        show.run();
    }
    String failure(String ip) {
        return ip+"\n"+(confirmed?"Epson L4160 подтверждён. Ошибка чтения счётчиков или серийного номера. ":"Модель не подтверждена. ");
    }
    boolean confirmed() { return confirmed; }
    boolean cancelled() { return cancelled; }
}

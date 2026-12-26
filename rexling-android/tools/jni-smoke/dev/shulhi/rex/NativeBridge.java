package dev.shulhi.rex;

import java.nio.ByteBuffer;
import java.util.Arrays;

/** Host JVM smoke test of the same JNI entry points used by Kotlin. */
public final class NativeBridge {
    static { System.load(System.getProperty("rex.native.library")); }
    public static native long create();
    public static native String command(long handle, String request);
    public static native String poll(long handle, long after);
    public static native long awaitUpdate(long handle,long after,long timeoutMs);
    public static native byte[] readUpdate(long handle,long after);
    public static native int readUpdateInto(long handle, long after, ByteBuffer target);
    public static native void destroy(long handle);

    public static void main(String[] args) throws Exception {
        long handle = create();
        if (handle <= 0) throw new AssertionError("No native handle");
        try {
            if (!command(handle, "{\"type\":\"preview\"}").isEmpty()) throw new AssertionError("Preview command failed");
            long deadline = System.nanoTime() + 5_000_000_000L;
            while (true) {
                String state = poll(handle, 0);
                if (state.contains("\"phase\":\"preview\"")) {
                    if (!state.contains("λ") || !state.contains("🦀")) throw new AssertionError("JNI Unicode conversion failed");
                    if (!state.contains("\"columns\":93") || !state.contains("\"rows\":31")) throw new AssertionError("Unexpected preview size");
                    if (state.contains("reconnect_token") || state.contains("\"ticket\"")) throw new AssertionError("Protocol secret exposed to UI");
                    break;
                }
                if (System.nanoTime() > deadline) throw new AssertionError("Preview timed out");
                Thread.sleep(20);
            }
            long revision=awaitUpdate(handle,0,1000);
            byte[] packet=readUpdate(handle,0);
            if (revision<=0 || packet.length<17) throw new AssertionError("Binary update missing");
            if (packet[0]!='R' || packet[1]!='X' || packet[2]!='T' || packet[3]!='8') throw new AssertionError("Expected RXT8 update header");
            String bytes=new String(packet,java.nio.charset.StandardCharsets.UTF_8);
            if (!bytes.contains("λ") || !bytes.contains("🦀")) throw new AssertionError("Binary UTF8 lost");
            ByteBuffer small = ByteBuffer.allocateDirect(16);
            int required = -readUpdateInto(handle, 0, small);
            if (required != packet.length) throw new AssertionError("Wrong overflow size");
            if (readUpdateInto(handle, 0, small) != -required) throw new AssertionError("Overflow packet was lost");
            ByteBuffer transfer = ByteBuffer.allocateDirect(required);
            if (readUpdateInto(handle, 0, transfer) != required) throw new AssertionError("Direct update missing");
            byte[] fromDirect = new byte[required];
            transfer.get(fromDirect);
            if (!Arrays.equals(packet, fromDirect)) throw new AssertionError("Direct packet differs");
            if (readUpdateInto(handle, revision, transfer) != 0) throw new AssertionError("Unexpected duplicate update");
            final long waitingHandle=handle;
            java.util.concurrent.atomic.AtomicReference<Throwable> waitError=new java.util.concurrent.atomic.AtomicReference<>();
            Thread waiter=new Thread(()-> {try {if(awaitUpdate(waitingHandle,Long.MAX_VALUE,1000)!=-1) throw new AssertionError("Destroy did not close notifier");} catch(Throwable error) {waitError.set(error);}});
            waiter.start();
            long other=create();
            if(!command(other,"{\"type\":\"preview\"}").isEmpty()) throw new AssertionError("Other handle blocked");
            destroy(other);destroy(handle);waiter.join(500);
            if(waiter.isAlive()) throw new AssertionError("Waiter held registry lock");
            if(waitError.get()!=null) throw new AssertionError("Notification reader failed",waitError.get());
            if (command(handle, "not-json").isEmpty()) throw new AssertionError("Invalid request accepted");
        } finally { destroy(handle); }
        destroy(handle); // Closed handles remain safe.
        if (!poll(handle, 0).isEmpty()) throw new AssertionError("Closed handle returned state");
        System.out.println("JNI smoke passed: handles, worker, snapshot, Unicode, secret redaction, and cleanup");
    }
}

/** What an extension does at its worst: threads at work for good, one waiting, one that takes a lock again and again. */
public final class Busy {
  static final long[] turns = new long[2]; static final Object lock = new Object(); static volatile long kept;
  static int deep(int n) { return n < 2 ? 1 : deep(n - 1) + deep(n - 2); }
  public static void start() {
    for (int i = 0; i < 2; i++) { int me = i; go(() -> { while (true) { deep(12); synchronized (lock) { turns[me]++; } } }); }
    go(() -> { try { while (true) Thread.sleep(50); } catch (InterruptedException e) { } });
    go(() -> { while (true) { byte[] b = new byte[200_000]; kept += b.length; try { Thread.sleep(5); } catch (InterruptedException e) { } } });
  }
  static void go(Runnable r) { Thread t = new Thread(r); t.setDaemon(true); t.start(); }
  public static long done() { synchronized (lock) { return turns[0] + turns[1]; } }
}

package android.app;

/**
 * The device's memory is the computer's, as it is on Android: extensions choose by it how much they do at once (StreamPlay
 * asks 40 sites at a time from 4 GB, 8 below 2 GB). What one app may use ({@link #getMemoryClass}) is this engine's heap,
 * and whether memory is short is judged by it. Where the runtime can't tell the device's (iPhone's has no
 * java.management), the heap is all that is known, and there it is also what counts.
 */
public class ActivityManager {
    public static class MemoryInfo {
        public long availMem;
        public long totalMem;
        public long threshold;
        public boolean lowMemory;
    }

    public void getMemoryInfo(MemoryInfo outInfo) {
        Runtime runtime = Runtime.getRuntime();
        long heap = runtime.maxMemory();
        long used = runtime.totalMemory() - runtime.freeMemory();
        outInfo.totalMem = Math.max(heap, DeviceMemory.BYTES);
        outInfo.availMem = outInfo.totalMem - used;
        outInfo.threshold = outInfo.totalMem / 10;
        outInfo.lowMemory = heap - used < heap / 10;
    }

    public boolean isLowRamDevice() { return false; }
    public int getMemoryClass() { return (int) (Runtime.getRuntime().maxMemory() / (1024 * 1024)); }

    private static final class DeviceMemory {
        /** 0 where the runtime doesn't tell. */
        static final long BYTES = read();

        private static long read() {
            try {
                Object system = java.lang.management.ManagementFactory.getOperatingSystemMXBean();
                return system instanceof com.sun.management.OperatingSystemMXBean ? ((com.sun.management.OperatingSystemMXBean) system).getTotalPhysicalMemorySize() : 0;
            } catch (Throwable e) {
                return 0;
            }
        }
    }
}

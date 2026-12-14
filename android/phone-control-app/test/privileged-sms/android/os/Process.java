package android.os;

public final class Process {
    public static int uid = 2000;
    public static int myUid() { return uid; }
    // Linux has /proc, so the bridge checks its owner even in the JVM tests.
    public static int myPid() { return Math.toIntExact(ProcessHandle.current().pid()); }
    public static void killProcess(int pid) {
        throw new AssertionError("A JVM test must never signal a host process: " + pid);
    }
}

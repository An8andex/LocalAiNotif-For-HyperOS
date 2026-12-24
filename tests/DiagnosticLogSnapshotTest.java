package io.github.an8andex.hyperdigest;

/** Offline regression checks for bounded DiagnosticLog snapshots. */
final class DiagnosticLogSnapshotTest {
    public static void main(String[] args) {
        snapshotStaysBoundedAndKeepsNewestLogs();
        System.out.println("DiagnosticLogSnapshotTest passed");
    }

    private static void snapshotStaysBoundedAndKeepsNewestLogs() {
        String body = "x".repeat(900);
        for (int i = 0; i < 40; i++) {
            DiagnosticLog.i("SnapshotTest", i + " " + body);
        }
        DiagnosticLog.Snapshot snapshot = DiagnosticLog.snapshot();
        require(snapshot.text.length() <= 16 * 1024 + 64, "snapshot stays near the 16K UTF-16 cap");
        require(snapshot.text.startsWith("... (truncated earlier logs) ...\n"),
                "truncated snapshot is marked");
        require(snapshot.text.contains("39 " + body), "newest entry is kept");
        require(!snapshot.text.contains("\n0 " + body), "oldest entry is dropped");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}

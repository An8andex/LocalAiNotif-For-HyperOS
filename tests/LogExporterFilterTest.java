package io.github.an8andex.hyperdigest;

import java.util.ArrayList;
import java.util.List;

/** Offline regression checks for logcat ownership filtering in LogExporter. */
final class LogExporterFilterTest {
    private static final int UI_PID = 1000;
    private static final int INFERENCE_PID = 2000;
    private static final int OTHER_PID = 3000;

    public static void main(String[] args) {
        mainLogcatDropsOtherProcesses();
        mainLogcatKeepsInferenceAndRelevantLines();
        mainLogcatKeepsRecentUiTail();
        crashLogcatFiltersByOwnerAndKeepsContinuations();
        System.out.println("LogExporterFilterTest passed");
    }

    private static String line(int pid, String level, String tag, String msg) {
        return "12-24 10:00:00.000  " + pid + "  " + pid + " " + level + " " + tag + ": " + msg;
    }

    private static void mainLogcatDropsOtherProcesses() {
        List<String> raw = List.of(
                line(OTHER_PID, "D", "OtherApp", "private notification text"),
                line(OTHER_PID, "E", "OtherApp", "unrelated failure"));
        List<String> out = LogExporter.filterAppAndInferenceLogcat(raw, UI_PID, INFERENCE_PID);
        require(out.isEmpty(), "ordinary lines from other apps are dropped");
    }

    private static void mainLogcatKeepsInferenceAndRelevantLines() {
        List<String> raw = List.of(
                line(INFERENCE_PID, "D", "SomeTag", "inference debug line"),
                line(OTHER_PID, "D", "LocalAiNotif", "module line from a restarted pid"),
                line(OTHER_PID, "D", "OtherApp", "MNN native line"),
                line(OTHER_PID, "D", "OtherApp", "plain line"));
        List<String> out = LogExporter.filterAppAndInferenceLogcat(raw, UI_PID, INFERENCE_PID);
        require(out.size() == 3, "inference pid and module-relevant lines survive, plain others do not");
        require(out.get(0).contains("inference debug line"), "inference pid debug line kept");
        require(out.get(1).contains("LocalAiNotif"), "module tag from another pid kept");
        require(out.get(2).contains("MNN native line"), "module-relevant message kept");
    }

    private static void mainLogcatKeepsRecentUiTail() {
        List<String> raw = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            raw.add(line(UI_PID, "D", "UiTag", "ui debug " + i));
        }
        raw.add(line(INFERENCE_PID, "D", "SomeTag", "inference line"));
        List<String> out = LogExporter.filterAppAndInferenceLogcat(raw, UI_PID, INFERENCE_PID);
        require(out.stream().noneMatch(s -> s.contains("ui debug 0")),
                "old UI debug line is dropped beyond the tail window");
        require(out.stream().anyMatch(s -> s.contains("ui debug 199")),
                "recent UI debug line is retained for context");
        require(out.stream().anyMatch(s -> s.contains("inference line")),
                "inference line is retained");
    }

    private static void crashLogcatFiltersByOwnerAndKeepsContinuations() {
        List<String> raw = List.of(
                "--------- beginning of crash",
                line(OTHER_PID, "E", "AndroidRuntime", "FATAL EXCEPTION: main"),
                "    at other.app.Example.run(Example.java:10)",
                line(OTHER_PID, "E", "OtherTag", "non-module crash line"),
                "    at other.app.Other.run(Other.java:20)",
                line(UI_PID, "E", "AndroidRuntime", "module crash"),
                "    at io.github.an8andex.hyperdigest.Example.run(Example.java:30)",
                line(INFERENCE_PID, "D", "InferenceTag", "inference line"));
        List<String> out = LogExporter.filterCrashLogcat(raw, UI_PID, INFERENCE_PID);
        require(out.size() == 5, "only relevant crash lines and their continuations survive");
        require(out.get(0).contains("FATAL EXCEPTION"), "module-relevant FATAL line kept");
        require(out.get(1).contains("other.app.Example.run"), "continuation follows a kept line");
        require(out.get(2).contains("module crash"), "ui pid crash line kept");
        require(out.get(4).contains("inference line"), "inference pid line kept");
        require(out.stream().noneMatch(s -> s.contains("non-module crash line")),
                "unrelated crash body is dropped");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}

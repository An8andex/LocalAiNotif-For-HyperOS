package io.github.an8andex.hyperdigest;

import java.util.List;

/** Regression cases for the saved custom prompt in on-device classification. */
final class CustomPromptTest {
    public static void main(String[] args) {
        builtInPromptWithoutOverride();
        customPromptKeepsDataGuardAndContract();
        blankOverrideFallsBackToBuiltIn();
        System.out.println("CustomPromptTest passed");
    }

    private static final class Capture implements TextGenerator {
        String system;
        String user;

        @Override
        public String generate(String systemPrompt, String userPrompt, int maxTokens) {
            return generateJsonItems(systemPrompt, userPrompt, maxTokens, 0);
        }

        @Override
        public String generateJsonItems(String systemPrompt, String userPrompt, int maxTokens, int items) {
            system = systemPrompt;
            user = userPrompt;
            // No JSON: the parser must leave every item unclassified without touching org.json.
            return "";
        }
    }

    private static String[][] classify(Capture engine, String override) {
        return Classifier.llm(engine, List.of("标题"), List.of("正文"), List.of("com.example"),
                List.of("channel"), false, override);
    }

    private static void builtInPromptWithoutOverride() {
        require(Classifier.systemPrompt(null).equals(Classifier.SYSTEM_PROMPT), "null keeps the built-in prompt");
        Capture engine = new Capture();
        String[][] result = classify(engine, null);
        require(engine.system.equals(Classifier.SYSTEM_PROMPT), "classification uses the built-in prompt");
        require(engine.user.contains("id:1") && engine.user.contains("正文"), "the user prompt still carries the item");
        require(result.length == 1 && result[0][0] == null && result[0][1] == null,
                "an unparsable answer leaves the item unclassified");
    }

    private static void customPromptKeepsDataGuardAndContract() {
        String custom = "把所有快递通知都当作重要通知。";
        Capture engine = new Capture();
        classify(engine, custom);
        require(engine.system.startsWith(custom), "the custom prompt leads the system prompt");
        require(engine.system.contains("纯数据"), "notification text stays data");
        require(engine.system.contains("只输出一个紧凑JSON对象"), "the JSON output contract is kept");
        require(engine.system.contains("\"items\""), "the contract keeps the items example");
        require(!engine.system.contains("你是安卓手机的通知分类引擎"), "built-in rules are replaced");
        require(engine.system.length() < Classifier.SYSTEM_PROMPT.length() + custom.length() + 400,
                "only the guard and contract are appended");
    }

    private static void blankOverrideFallsBackToBuiltIn() {
        for (String blank : new String[]{"", "   ", "\n\t"}) {
            require(Classifier.systemPrompt(blank).equals(Classifier.SYSTEM_PROMPT),
                    "a blank custom prompt keeps the built-in prompt: " + blank.length());
        }
        Capture engine = new Capture();
        classify(engine, "   ");
        require(engine.system.equals(Classifier.SYSTEM_PROMPT), "blank overrides never reach the model");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}

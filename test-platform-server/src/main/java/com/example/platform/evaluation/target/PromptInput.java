package com.example.platform.evaluation.target;

import java.util.List;

/** TargetAdapter.invoke 输入 —— 多轮 Message。 */
public record PromptInput(List<Message> messages) {

    /** 单轮快捷构造。 */
    public static PromptInput single(String role, String content) {
        return new PromptInput(List.of(new Message(role, content)));
    }

    /** 单轮 user 消息快捷构造。 */
    public static PromptInput user(String content) {
        return single("user", content);
    }
}

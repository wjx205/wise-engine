/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.nageoffer.ai.ragent.rag.core.agent;

import cn.hutool.core.util.StrUtil;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.nageoffer.ai.ragent.framework.convention.ChatMessage;
import com.nageoffer.ai.ragent.framework.convention.ChatRequest;
import com.nageoffer.ai.ragent.infra.chat.LLMService;
import com.nageoffer.ai.ragent.infra.util.LLMResponseCleaner;
import com.nageoffer.ai.ragent.rag.core.prompt.PromptTemplateLoader;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class CriticAgent {

    private static final String CRITIC_SYSTEM_PATH = "prompt/agent-critic-system.st";
    private static final String CRITIC_USER_PATH = "prompt/agent-critic-user.st";

    private final LLMService llmService;
    private final PromptTemplateLoader templateLoader;

    public CriticResult review(AgentContext ctx, String draftAnswer) {
        if (StrUtil.isBlank(draftAnswer)) {
            return new CriticResult(CriticResult.Verdict.PASS, "");
        }

        String sourceDocs = buildSourceDocs(ctx);
        if (StrUtil.isBlank(sourceDocs)) {
            log.info("Critic 审查跳过：无源文档可供核查");
            return new CriticResult(CriticResult.Verdict.PASS, "");
        }

        String systemPrompt = templateLoader.load(CRITIC_SYSTEM_PATH);
        String userPrompt = templateLoader.render(CRITIC_USER_PATH, Map.of(
                "question", ctx.getRewriteResult() != null
                        ? ctx.getRewriteResult().rewrittenQuestion()
                        : ctx.getQuestion(),
                "draft_answer", draftAnswer,
                "source_documents", sourceDocs
        ));

        ChatRequest request = ChatRequest.builder()
                .messages(List.of(
                        ChatMessage.system(systemPrompt),
                        ChatMessage.user(userPrompt)
                ))
                .temperature(0.1D)
                .topP(1D)
                .build();

        try {
            String raw = llmService.chat(request);
            return parseVerdict(raw);
        } catch (Exception e) {
            log.error("Critic 审查执行失败", e);
            return new CriticResult(CriticResult.Verdict.PASS, "");
        }
    }

    private String buildSourceDocs(AgentContext ctx) {
        StringBuilder sb = new StringBuilder();
        String kb = ctx.getKbContext().toString();
        String mcp = ctx.getMcpContext().toString();
        if (StrUtil.isNotBlank(kb)) {
            sb.append("### 知识库文档\n").append(kb).append("\n\n");
        }
        if (StrUtil.isNotBlank(mcp)) {
            sb.append("### 业务系统数据\n").append(mcp);
        }
        return sb.toString().trim();
    }

    private CriticResult parseVerdict(String raw) {
        if (StrUtil.isBlank(raw)) {
            return new CriticResult(CriticResult.Verdict.PASS, "");
        }
        try {
            String json = LLMResponseCleaner.stripMarkdownCodeFence(raw).trim();
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            String verdictStr = obj.has("verdict")
                    ? obj.get("verdict").getAsString()
                    : "PASS";
            String feedback = obj.has("feedback")
                    ? obj.get("feedback").getAsString()
                    : "";
            CriticResult.Verdict verdict = "REVISE".equalsIgnoreCase(verdictStr)
                    ? CriticResult.Verdict.REVISE
                    : CriticResult.Verdict.PASS;
            return new CriticResult(verdict, feedback);
        } catch (Exception e) {
            log.error("解析 Critic 审查结果失败: {}", raw, e);
            return new CriticResult(CriticResult.Verdict.PASS, "");
        }
    }
}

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

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.nageoffer.ai.ragent.framework.convention.ChatMessage;
import com.nageoffer.ai.ragent.framework.convention.ChatRequest;
import com.nageoffer.ai.ragent.infra.chat.LLMService;
import com.nageoffer.ai.ragent.infra.chat.StreamCallback;
import com.nageoffer.ai.ragent.infra.chat.StreamCancellationHandle;
import com.nageoffer.ai.ragent.rag.core.guidance.GuidanceDecision;
import com.nageoffer.ai.ragent.rag.core.guidance.IntentGuidanceService;
import com.nageoffer.ai.ragent.rag.core.intent.IntentResolver;
import com.nageoffer.ai.ragent.rag.core.memory.ConversationMemoryService;
import com.nageoffer.ai.ragent.rag.core.prompt.PromptTemplateLoader;
import com.nageoffer.ai.ragent.rag.core.rewrite.QueryRewriteService;
import com.nageoffer.ai.ragent.rag.core.rewrite.RewriteResult;
import com.nageoffer.ai.ragent.rag.dto.SubQuestionIntent;
import com.nageoffer.ai.ragent.rag.service.handler.StreamTaskManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

import static com.nageoffer.ai.ragent.rag.constant.RAGConstant.CHAT_SYSTEM_PROMPT_PATH;

@Slf4j
@Service
@RequiredArgsConstructor
public class AgentPipeline {

    private final ConversationMemoryService memoryService;
    private final QueryRewriteService queryRewriteService;
    private final IntentResolver intentResolver;
    private final IntentGuidanceService guidanceService;
    private final ReactLoopExecutor reactLoopExecutor;
    private final CriticAgent criticAgent;
    private final LLMService llmService;
    private final PromptTemplateLoader promptTemplateLoader;
    private final StreamTaskManager taskManager;
    private final AgentProperties agentProperties;

    public void execute(AgentContext ctx) {
        // Stage 1: load memory (includes short-term + summary + long-term semantic retrieval)
        List<ChatMessage> history = memoryService.loadAndAppend(
                ctx.getConversationId(),
                ctx.getUserId(),
                ChatMessage.user(ctx.getQuestion())
        );
        ctx.setHistory(history);

        // Stage 2: rewrite query
        RewriteResult rewriteResult = queryRewriteService.rewriteWithSplit(ctx.getQuestion(), history);
        ctx.setRewriteResult(rewriteResult);

        // Stage 3: resolve intents
        List<SubQuestionIntent> subIntents = intentResolver.resolve(rewriteResult);
        ctx.setSubIntents(subIntents);

        // Stage 4: guidance - if ambiguous, ask user to clarify (short circuit)
        GuidanceDecision guidance = guidanceService.detectAmbiguity(
                rewriteResult.rewrittenQuestion(), subIntents);
        if (guidance.isPrompt()) {
            StreamCallback callback = ctx.getCallback();
            callback.onContent(guidance.getPrompt());
            callback.onComplete();
            return;
        }

        // Stage 5: system-only - if all intents are system type, respond directly (short circuit)
        if (handleSystemOnly(ctx)) {
            return;
        }

        // Stage 6: ReAct loop - iterative thinking, searching, tool calling
        reactLoopExecutor.run(ctx);

        // Stage 7: generate draft answer (non-streaming)
        String draftAnswer = generateDraftAnswer(ctx);
        ctx.setDraftAnswer(draftAnswer);

        // Stage 8: critic review
        if (agentProperties.isCriticEnabled()) {
            CriticResult criticResult = criticAgent.review(ctx, draftAnswer);
            if (!criticResult.isPassed() && StrUtil.isNotBlank(criticResult.feedback())) {
                ctx.setCriticFeedback(criticResult.feedback());
                log.info("Critic 要求修改: {}", criticResult.feedback());
                String revised = generateRevisedAnswer(ctx);
                ctx.setDraftAnswer(revised);
            }
        }

        // Stage 9: stream final answer to user
        streamFinalAnswer(ctx);
    }

    private boolean handleSystemOnly(AgentContext ctx) {
        List<SubQuestionIntent> subIntents = ctx.getSubIntents();
        if (CollUtil.isEmpty(subIntents)) {
            return false;
        }
        boolean allSystemOnly = subIntents.stream()
                .allMatch(si -> intentResolver.isSystemOnly(si.nodeScores()));
        if (!allSystemOnly) {
            return false;
        }
        String customPrompt = subIntents.stream()
                .flatMap(si -> si.nodeScores().stream())
                .map(ns -> ns.getNode().getPromptTemplate())
                .filter(StrUtil::isNotBlank)
                .findFirst()
                .orElse(null);

        String systemPrompt = StrUtil.isNotBlank(customPrompt)
                ? customPrompt
                : promptTemplateLoader.load(CHAT_SYSTEM_PROMPT_PATH);

        List<ChatMessage> messages = new ArrayList<>();
        messages.add(ChatMessage.system(systemPrompt));
        if (CollUtil.isNotEmpty(ctx.getHistory())) {
            messages.addAll(ctx.getHistory());
        }
        messages.add(ChatMessage.user(ctx.getRewriteResult().rewrittenQuestion()));

        ChatRequest req = ChatRequest.builder()
                .messages(messages)
                .temperature(0.7D)
                .thinking(false)
                .build();
        StreamCancellationHandle handle = llmService.streamChat(req, ctx.getCallback());
        taskManager.bindHandle(ctx.getTaskId(), handle);
        return true;
    }

    private String generateDraftAnswer(AgentContext ctx) {
        String question = ctx.getRewriteResult().rewrittenQuestion();
        String kbContext = ctx.getKbContext().toString();
        String mcpContext = ctx.getMcpContext().toString();

        List<ChatMessage> messages = new ArrayList<>();
        messages.add(ChatMessage.system("你是一个企业内部知识助手。根据提供的参考信息回答用户问题。"));

        if (CollUtil.isNotEmpty(ctx.getHistory())) {
            messages.addAll(ctx.getHistory());
        }

        StringBuilder userMsg = new StringBuilder();
        if (StrUtil.isNotBlank(kbContext)) {
            userMsg.append("## 知识库检索结果\n").append(kbContext).append("\n\n");
        }
        if (StrUtil.isNotBlank(mcpContext)) {
            userMsg.append("## 业务系统数据\n").append(mcpContext).append("\n\n");
        }
        userMsg.append("## 用户问题\n").append(question);
        messages.add(ChatMessage.user(userMsg.toString()));

        ChatRequest request = ChatRequest.builder()
                .messages(messages)
                .temperature(ctx.isDeepThinking() ? 0.3D : 0D)
                .thinking(false)
                .build();
        return llmService.chat(request);
    }

    private String generateRevisedAnswer(AgentContext ctx) {
        String question = ctx.getRewriteResult().rewrittenQuestion();
        String kbContext = ctx.getKbContext().toString();
        String mcpContext = ctx.getMcpContext().toString();
        String feedback = ctx.getCriticFeedback();

        List<ChatMessage> messages = new ArrayList<>();
        messages.add(ChatMessage.system(
                "你是企业内部知识助手。审查员给出了反馈，请根据反馈修正你的回答。严格按参考信息回答，不要编造。"));

        if (CollUtil.isNotEmpty(ctx.getHistory())) {
            messages.addAll(ctx.getHistory());
        }

        StringBuilder userMsg = new StringBuilder();
        userMsg.append("## 审查反馈\n").append(feedback).append("\n\n");
        if (StrUtil.isNotBlank(kbContext)) {
            userMsg.append("## 知识库检索结果\n").append(kbContext).append("\n\n");
        }
        if (StrUtil.isNotBlank(mcpContext)) {
            userMsg.append("## 业务系统数据\n").append(mcpContext).append("\n\n");
        }
        userMsg.append("## 用户问题\n").append(question).append("\n\n");
        userMsg.append("## 原始回答\n").append(ctx.getDraftAnswer()).append("\n\n");
        userMsg.append("请根据审查反馈修正以上回答。");
        messages.add(ChatMessage.user(userMsg.toString()));

        ChatRequest request = ChatRequest.builder()
                .messages(messages)
                .temperature(ctx.isDeepThinking() ? 0.3D : 0D)
                .thinking(false)
                .build();
        return llmService.chat(request);
    }

    private void streamFinalAnswer(AgentContext ctx) {
        String finalAnswer = ctx.getDraftAnswer();
        StreamCallback callback = ctx.getCallback();

        if (StrUtil.isBlank(finalAnswer)) {
            callback.onContent("抱歉，未能生成有效回答。");
            callback.onComplete();
            return;
        }

        StreamCancellationHandle handle = llmService.streamChat(finalAnswer, callback);
        taskManager.bindHandle(ctx.getTaskId(), handle);
    }
}

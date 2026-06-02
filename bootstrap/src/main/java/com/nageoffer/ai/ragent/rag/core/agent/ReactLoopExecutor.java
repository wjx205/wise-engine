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
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.nageoffer.ai.ragent.framework.convention.ChatMessage;
import com.nageoffer.ai.ragent.framework.convention.ChatRequest;
import com.nageoffer.ai.ragent.infra.chat.LLMService;
import com.nageoffer.ai.ragent.infra.util.LLMResponseCleaner;
import com.nageoffer.ai.ragent.rag.core.mcp.McpParameterExtractor;
import com.nageoffer.ai.ragent.rag.core.mcp.McpToolExecutor;
import com.nageoffer.ai.ragent.rag.core.mcp.McpToolRegistry;
import com.nageoffer.ai.ragent.rag.core.prompt.PromptTemplateLoader;
import com.nageoffer.ai.ragent.rag.core.retrieve.RetrievalEngine;
import com.nageoffer.ai.ragent.rag.dto.AgentStepPayload;
import com.nageoffer.ai.ragent.rag.dto.RetrievalContext;
import com.nageoffer.ai.ragent.rag.dto.SubQuestionIntent;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class ReactLoopExecutor {

    private static final String REACT_SYSTEM_PATH = "prompt/agent-react-system.st";
    private static final String REACT_USER_PATH = "prompt/agent-react-user.st";
    private static final Gson GSON = new Gson();

    private final LLMService llmService;
    private final PromptTemplateLoader templateLoader;
    private final RetrievalEngine retrievalEngine;
    private final McpToolRegistry mcpToolRegistry;
    private final AgentProperties agentProperties;

    public void run(AgentContext ctx) {
        int maxIterations = agentProperties.getMaxIterations();
        String systemPrompt = templateLoader.load(REACT_SYSTEM_PATH);

        for (int i = 1; i <= maxIterations; i++) {
            log.info("ReAct 循环第 {} / {} 轮，taskId：{}", i, maxIterations, ctx.getTaskId());
            long startMs = System.currentTimeMillis();

            ActionDecision decision = think(ctx, systemPrompt, i, maxIterations);
            if (decision == null) {
                log.warn("ReAct 第 {} 轮 LLM 决策解析失败，终止循环", i);
                break;
            }

            AgentStep.AgentStepBuilder stepBuilder = AgentStep.builder()
                    .iteration(i)
                    .action(decision.action)
                    .thought(decision.thought)
                    .actionDetail(decision.actionInput)
                    .startTimeMs(startMs);

            if (decision.action == AgentAction.FINISH) {
                stepBuilder.endTimeMs(System.currentTimeMillis());
                ctx.getSteps().add(stepBuilder.build());
                emitStep(ctx, stepBuilder.build());
                log.info("ReAct 循环在第 {} 轮结束，Agent 决定 FINISH", i);
                break;
            }

            String observation = act(ctx, decision);
            stepBuilder.observation(observation)
                    .endTimeMs(System.currentTimeMillis());
            AgentStep step = stepBuilder.build();
            ctx.getSteps().add(step);
            emitStep(ctx, step);

            if (i >= maxIterations) {
                log.info("ReAct 循环达到最大迭代次数 {}，强制结束", maxIterations);
            }
        }
    }

    private ActionDecision think(AgentContext ctx, String systemPrompt, int iteration, int maxIterations) {
        String userPrompt = templateLoader.render(REACT_USER_PATH, Map.of(
                "question", ctx.getRewriteResult() != null
                        ? ctx.getRewriteResult().rewrittenQuestion()
                        : ctx.getQuestion(),
                "history", formatHistory(ctx.getHistory()),
                "kb_context", ctx.getKbContext().toString(),
                "mcp_context", ctx.getMcpContext().toString(),
                "iteration", String.valueOf(iteration),
                "max_iterations", String.valueOf(maxIterations)
        ));

        ChatRequest request = ChatRequest.builder()
                .messages(List.of(
                        ChatMessage.system(systemPrompt),
                        ChatMessage.user(userPrompt)
                ))
                .temperature(0.1D)
                .topP(1D)
                .build();

        String raw = llmService.chat(request);
        return parseDecision(raw);
    }

    private String act(AgentContext ctx, ActionDecision decision) {
        try {
            return switch (decision.action) {
                case SEARCH_KB -> executeSearch(ctx, decision.actionInput);
                case CALL_MCP -> executeMcp(ctx, decision.actionInput);
                default -> "";
            };
        } catch (Exception e) {
            log.error("Agent 执行动作失败: {}", decision.action, e);
            return "执行失败: " + e.getMessage();
        }
    }

    private String executeSearch(AgentContext ctx, String query) {
        SubQuestionIntent intent = new SubQuestionIntent(query, List.of());
        RetrievalContext result = retrievalEngine.retrieve(List.of(intent), 5);

        String kbText = StrUtil.emptyIfNull(result.getKbContext());
        if (StrUtil.isNotBlank(kbText)) {
            ctx.getKbContext().append("\n\n[搜索: ").append(query).append("]\n").append(kbText);
            return "检索到相关文档内容，共 " + kbText.length() + " 字符";
        } else {
            return "未检索到相关文档";
        }
    }

    private String executeMcp(AgentContext ctx, String actionInput) {
        JsonObject input;
        try {
            input = JsonParser.parseString(actionInput).getAsJsonObject();
        } catch (Exception e) {
            return "MCP 参数解析失败: " + e.getMessage();
        }

        String toolName = input.has("tool") ? input.get("tool").getAsString() : actionInput;
        JsonObject params = input.has("params") ? input.getAsJsonObject("params") : new JsonObject();

        Optional<McpToolExecutor> executorOpt = mcpToolRegistry.getExecutor(toolName);
        if (executorOpt.isEmpty()) {
            return "工具不存在: " + toolName + "，可用工具: " + mcpToolRegistry.listAllTools().stream()
                    .map(Tool::name)
                    .collect(Collectors.joining(", "));
        }

        McpToolExecutor executor = executorOpt.get();
        Map<String, Object> paramsMap = new HashMap<>();
        params.entrySet().forEach(e -> paramsMap.put(e.getKey(), GSON.fromJson(e.getValue(), Object.class)));

        CallToolResult result = executor.execute(paramsMap);
        String text = extractTextFromResult(result);
        ctx.getMcpContext().append("\n\n[工具: ").append(toolName).append("]\n").append(text);
        return "工具调用成功: " + text;
    }

    private String extractTextFromResult(CallToolResult result) {
        if (result == null) {
            return "无返回结果";
        }
        if (CollUtil.isEmpty(result.content())) {
            return result.toString();
        }
        return result.content().stream()
                .filter(c -> c instanceof TextContent)
                .map(c -> ((TextContent) c).text())
                .collect(Collectors.joining("\n"));
    }

    private void emitStep(AgentContext ctx, AgentStep step) {
        try {
            AgentStepPayload payload = AgentStepPayload.builder()
                    .iteration(step.getIteration())
                    .action(step.getAction() != null ? step.getAction().getLabel() : "")
                    .thought(step.getThought())
                    .actionDetail(step.getActionDetail())
                    .resultSummary(step.getObservation())
                    .timestamp(System.currentTimeMillis())
                    .build();
            ctx.getCallback().onCustomEvent("agent_step", payload);
        } catch (Exception e) {
            log.warn("发送 Agent 步骤事件失败", e);
        }
    }

    private String formatHistory(List<ChatMessage> history) {
        if (CollUtil.isEmpty(history)) {
            return "";
        }
        StringBuilder sb = new StringBuilder("## 对话历史\n");
        for (ChatMessage msg : history) {
            String role = switch (msg.getRole()) {
                case USER -> "用户";
                case ASSISTANT -> "助手";
                case SYSTEM -> "";
            };
            if (StrUtil.isNotBlank(role)) {
                sb.append(role).append(": ").append(msg.getContent()).append("\n");
            }
        }
        return sb.toString();
    }

    private ActionDecision parseDecision(String raw) {
        if (StrUtil.isBlank(raw)) {
            return null;
        }
        try {
            String json = LLMResponseCleaner.stripMarkdownCodeFence(raw).trim();
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            String thought = obj.has("thought") ? obj.get("thought").getAsString() : "";
            String actionCode = obj.has("action") ? obj.get("action").getAsString() : "";
            String actionInput = obj.has("action_input") ? obj.get("action_input").getAsString() : "";

            AgentAction action = AgentAction.fromCode(actionCode);
            if (action == null) {
                log.warn("未知的 Agent 动作: {}，默认 FINISH", actionCode);
                action = AgentAction.FINISH;
            }
            return new ActionDecision(action, thought, actionInput);
        } catch (Exception e) {
            log.error("解析 Agent 决策 JSON 失败: {}", raw, e);
            return null;
        }
    }

    private record ActionDecision(AgentAction action, String thought, String actionInput) {
    }
}

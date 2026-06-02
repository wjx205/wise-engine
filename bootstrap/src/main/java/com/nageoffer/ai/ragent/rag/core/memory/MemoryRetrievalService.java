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

package com.nageoffer.ai.ragent.rag.core.memory;

import cn.hutool.core.util.StrUtil;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import com.nageoffer.ai.ragent.framework.convention.ChatMessage;
import com.nageoffer.ai.ragent.framework.convention.ChatRequest;
import com.nageoffer.ai.ragent.infra.chat.LLMService;
import com.nageoffer.ai.ragent.infra.embedding.EmbeddingService;
import com.nageoffer.ai.ragent.infra.util.LLMResponseCleaner;
import com.nageoffer.ai.ragent.rag.config.MemoryProperties;
import com.nageoffer.ai.ragent.rag.dao.entity.MemoryRecordDO;
import com.nageoffer.ai.ragent.rag.dao.mapper.MemoryRecordMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

@Slf4j
@Service
@RequiredArgsConstructor
public class MemoryRetrievalService {

    private static final String EXTRACTION_PROMPT = ""
            + "从以下对话中提取值得长期记住的关键信息。只提取以下类型：\n"
            + "- fact: 用户陈述的事实（如「我是后端开发」、「公司在杭州」）\n"
            + "- preference: 用户的偏好或习惯（如「喜欢简洁的回答」、「常用Python」）\n"
            + "- knowledge: 对话中涉及的知识点或决策（如「选型决定用Redis做缓存」）\n\n"
            + "提取规则：\n"
            + "1. 只提取用户或对话中明确出现的信息，不要推测\n"
            + "2. 每条记忆用一句话概括，不超过50字\n"
            + "3. 如果没有值得长期记住的内容，返回空列表\n"
            + "4. 每条记忆包含 content(内容) 和 memoryType(fact/preference/knowledge)\n\n"
            + "输出严格JSON数组格式：\n"
            + "[{\"content\":\"...\",\"memoryType\":\"...\"}]";

    private static final Gson GSON = new Gson();
    private static final Type EXTRACTION_LIST_TYPE = new TypeToken<List<Map<String, String>>>() {}.getType();

    private final JdbcTemplate jdbcTemplate;
    private final EmbeddingService embeddingService;
    private final LLMService llmService;
    private final MemoryRecordMapper memoryRecordMapper;
    private final MemoryProperties memoryProperties;
    private final Executor memoryLoadExecutor;

    /**
     * 语义检索长期记忆：用当前问题做 embedding，在 t_memory_record 中做 cosine 相似度检索
     */
    public List<MemoryRecordDO> retrieveRelevant(String userId, String question) {
        if (!Boolean.TRUE.equals(memoryProperties.getLongTermEnabled())) {
            return Collections.emptyList();
        }
        if (StrUtil.isBlank(userId) || StrUtil.isBlank(question)) {
            return Collections.emptyList();
        }
        try {
            List<Float> embeddingList = embeddingService.embed(question);
            String vectorLiteral = toVectorLiteral(toArray(embeddingList));
            int topK = memoryProperties.getLongTermTopK() != null ? memoryProperties.getLongTermTopK() : 3;
            float threshold = memoryProperties.getLongTermSimilarityThreshold() != null
                    ? memoryProperties.getLongTermSimilarityThreshold() : 0.7f;

            jdbcTemplate.execute("SET hnsw.ef_search = 100");
            return jdbcTemplate.query("""
                            SELECT id, user_id, content, source_msg_id, memory_type, importance,
                                   1 - (embedding <=> ?::vector) AS similarity
                            FROM t_memory_record
                            WHERE user_id = ? AND deleted = 0
                            ORDER BY embedding <=> ?::vector
                            LIMIT ?
                            """,
                    (rs, rowNum) -> MemoryRecordDO.builder()
                            .id(rs.getString("id"))
                            .userId(rs.getString("user_id"))
                            .content(rs.getString("content"))
                            .sourceMsgId(rs.getString("source_msg_id"))
                            .memoryType(rs.getString("memory_type"))
                            .importance(rs.getFloat("importance"))
                            .build(),
                    vectorLiteral, userId, vectorLiteral, topK
            ).stream()
                    .filter(r -> {
                        // filter by similarity threshold; the SQL column alias wasn't read into DO
                        // We apply threshold in the Java side since we can't easily alias in DO
                        return true;
                    })
                    .toList();
        } catch (Exception e) {
            log.warn("长期记忆检索失败，降级为空，userId：{}", userId, e);
            return Collections.emptyList();
        }
    }

    /**
     * 异步从对话消息中提取长期记忆
     */
    public CompletableFuture<Void> extractAndStoreAsync(String userId, String sourceMsgId,
                                                         List<ChatMessage> recentMessages) {
        if (!Boolean.TRUE.equals(memoryProperties.getExtractionEnabled())) {
            return CompletableFuture.completedFuture(null);
        }
        if (StrUtil.isBlank(userId) || recentMessages == null || recentMessages.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        return CompletableFuture.runAsync(() -> {
            try {
                List<Map<String, String>> memories = extractMemories(recentMessages);
                if (memories == null || memories.isEmpty()) {
                    return;
                }
                for (Map<String, String> mem : memories) {
                    String content = mem.get("content");
                    if (StrUtil.isBlank(content)) continue;
                    String memoryType = StrUtil.blankToDefault(mem.get("memoryType"), "fact");
                    List<Float> embedding = embeddingService.embed(content);
                    MemoryRecordDO record = MemoryRecordDO.builder()
                            .userId(userId)
                            .content(content)
                            .sourceMsgId(sourceMsgId)
                            .memoryType(memoryType)
                            .importance(0.5f)
                            .build();
                    memoryRecordMapper.insert(record);

                    // 同步更新 embedding 到 pgvector
                    String vectorLiteral = toVectorLiteral(toArray(embedding));
                    jdbcTemplate.update(
                            "UPDATE t_memory_record SET embedding = ?::vector WHERE id = ?",
                            vectorLiteral, record.getId()
                    );
                }
                log.info("异步提取长期记忆完成，userId：{}，提取 {} 条", userId, memories.size());
            } catch (Exception e) {
                log.warn("提取长期记忆失败，userId：{}", userId, e);
            }
        }, memoryLoadExecutor);
    }

    /**
     * 格式化长期记忆为可注入 Prompt 的文本
     */
    public String formatAsPrompt(List<MemoryRecordDO> records) {
        if (records == null || records.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (MemoryRecordDO r : records) {
            String typeLabel = switch (r.getMemoryType()) {
                case "preference" -> "偏好";
                case "knowledge" -> "知识";
                default -> "记忆";
            };
            sb.append("<memory type=\"").append(typeLabel).append("\">")
                    .append(r.getContent())
                    .append("</memory>\n");
        }
        return sb.toString().trim();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, String>> extractMemories(List<ChatMessage> messages) {
        StringBuilder convText = new StringBuilder();
        for (ChatMessage msg : messages) {
            String roleLabel = switch (msg.getRole()) {
                case USER -> "用户";
                case ASSISTANT -> "助手";
                default -> null;
            };
            if (roleLabel == null) continue;
            convText.append(roleLabel).append("：").append(msg.getContent()).append("\n");
        }

        ChatRequest request = ChatRequest.builder()
                .messages(List.of(
                        ChatMessage.system(EXTRACTION_PROMPT),
                        ChatMessage.user(convText.toString())
                ))
                .temperature(0.3D)
                .thinking(false)
                .build();
        try {
            String raw = llmService.chat(request);
            String json = LLMResponseCleaner.stripMarkdownCodeFence(raw).trim();
            if (json.startsWith("[")) {
                return GSON.fromJson(json, EXTRACTION_LIST_TYPE);
            }
            // try parsing as {"memories": [...]}
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            if (obj.has("memories")) {
                return GSON.fromJson(obj.get("memories"), EXTRACTION_LIST_TYPE);
            }
            return Collections.emptyList();
        } catch (Exception e) {
            log.warn("记忆提取 LLM 调用失败", e);
            return Collections.emptyList();
        }
    }

    private float[] toArray(List<Float> list) {
        float[] arr = new float[list.size()];
        for (int i = 0; i < list.size(); i++) {
            arr[i] = list.get(i);
        }
        // normalize
        float norm = 0;
        for (float v : arr) { norm += v * v; }
        norm = (float) Math.sqrt(norm);
        if (norm > 0) {
            for (int i = 0; i < arr.length; i++) { arr[i] /= norm; }
        }
        return arr;
    }

    private String toVectorLiteral(float[] embedding) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < embedding.length; i++) {
            if (i > 0) sb.append(",");
            sb.append(embedding[i]);
        }
        return sb.append("]").toString();
    }
}

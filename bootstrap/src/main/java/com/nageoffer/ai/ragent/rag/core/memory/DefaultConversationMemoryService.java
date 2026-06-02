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

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.nageoffer.ai.ragent.framework.convention.ChatMessage;
import com.nageoffer.ai.ragent.rag.dao.entity.MemoryRecordDO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

@Slf4j
@Service
public class DefaultConversationMemoryService implements ConversationMemoryService {

    private final ConversationMemoryStore memoryStore;
    private final ConversationMemorySummaryService summaryService;
    private final MemoryRetrievalService memoryRetrievalService;
    private final Executor memoryLoadExecutor;

    public DefaultConversationMemoryService(ConversationMemoryStore memoryStore,
                                            ConversationMemorySummaryService summaryService,
                                            MemoryRetrievalService memoryRetrievalService,
                                            Executor memoryLoadExecutor) {
        this.memoryStore = memoryStore;
        this.summaryService = summaryService;
        this.memoryRetrievalService = memoryRetrievalService;
        this.memoryLoadExecutor = memoryLoadExecutor;
    }

    @Override
    public List<ChatMessage> load(String conversationId, String userId) {
        // 参数校验
        if (StrUtil.isBlank(conversationId) || StrUtil.isBlank(userId)) {
            return List.of();
        }

        long startTime = System.currentTimeMillis();
        try {
            // 三路并行加载：摘要 + 历史记录 + 长期语义记忆
            CompletableFuture<ChatMessage> summaryFuture = CompletableFuture.supplyAsync(
                    () -> loadSummaryWithFallback(conversationId, userId), memoryLoadExecutor
            );
            CompletableFuture<List<ChatMessage>> historyFuture = CompletableFuture.supplyAsync(
                    () -> loadHistoryWithFallback(conversationId, userId), memoryLoadExecutor
            );
            CompletableFuture<List<MemoryRecordDO>> longTermFuture = CompletableFuture.supplyAsync(
                    () -> loadLongTermWithFallback(userId), memoryLoadExecutor
            );

            // 等待所有任务完成后合并结果
            return CompletableFuture.allOf(summaryFuture, historyFuture, longTermFuture)
                    .thenApply(v -> {
                        ChatMessage summary = summaryFuture.join();
                        List<ChatMessage> history = historyFuture.join();
                        List<MemoryRecordDO> longTermMemories = longTermFuture.join();
                        log.debug("加载对话记忆 - conversationId: {}, userId: {}, 摘要: {}, 历史消息数: {}, 长期记忆: {}, 耗时: {}ms",
                                conversationId, userId, summary != null, history.size(),
                                longTermMemories != null ? longTermMemories.size() : 0,
                                System.currentTimeMillis() - startTime);
                        return assembleMemory(summary, history, longTermMemories);
                    })
                    .join();
        } catch (Exception e) {
            log.error("加载对话记忆失败 - conversationId: {}, userId: {}", conversationId, userId, e);
            return List.of();
        }
    }

    /**
     * 加载摘要，失败时返回 null
     */
    private ChatMessage loadSummaryWithFallback(String conversationId, String userId) {
        try {
            return summaryService.loadLatestSummary(conversationId, userId);
        } catch (Exception e) {
            log.warn("加载摘要失败，将跳过摘要 - conversationId: {}, userId: {}", conversationId, userId, e);
            return null;
        }
    }

    /**
     * 加载历史记录，失败时返回空列表
     */
    private List<ChatMessage> loadHistoryWithFallback(String conversationId, String userId) {
        try {
            List<ChatMessage> history = memoryStore.loadHistory(conversationId, userId);
            return history != null ? history : List.of();
        } catch (Exception e) {
            log.error("加载历史记录失败 - conversationId: {}, userId: {}", conversationId, userId, e);
            return List.of();
        }
    }

    @Override
    public String append(String conversationId, String userId, ChatMessage message) {
        if (StrUtil.isBlank(conversationId) || StrUtil.isBlank(userId)) {
            return null;
        }
        String messageId = memoryStore.append(conversationId, userId, message);
        summaryService.compressIfNeeded(conversationId, userId, message);

        // 异步提取长期记忆
        try {
            List<ChatMessage> recent = memoryStore.loadHistory(conversationId, userId);
            if (CollUtil.isNotEmpty(recent)) {
                memoryRetrievalService.extractAndStoreAsync(userId, messageId, recent);
            }
        } catch (Exception e) {
            log.warn("触发长期记忆提取失败", e);
        }
        return messageId;
    }

    private List<ChatMessage> assembleMemory(ChatMessage summary, List<ChatMessage> messages,
                                              List<MemoryRecordDO> longTermMemories) {
        List<ChatMessage> result = new ArrayList<>();
        // 长期记忆：优先注入（语义相关的历史记忆）
        if (CollUtil.isNotEmpty(longTermMemories)) {
            String formattedLt = memoryRetrievalService.formatAsPrompt(longTermMemories);
            if (StrUtil.isNotBlank(formattedLt)) {
                result.add(ChatMessage.system(
                        "以下是对话历史中与当前问题语义相关的长期记忆。若与当前问题无关请忽略：\n"
                                + formattedLt
                ));
            }
        }
        // 摘要
        if (summary != null) {
            result.add(summaryService.decorateIfNeeded(summary));
        }
        // 短期记忆（滑动窗口）
        if (CollUtil.isNotEmpty(messages)) {
            result.addAll(messages);
        }
        return result;
    }

    private List<MemoryRecordDO> loadLongTermWithFallback(String userId) {
        try {
            return memoryRetrievalService.retrieveRelevant(userId, "");
        } catch (Exception e) {
            log.warn("加载长期记忆失败，已降级", e);
            return Collections.emptyList();
        }
    }

    private List<ChatMessage> attachSummary(ChatMessage summary, List<ChatMessage> messages) {
        // 确保返回值不为 null
        if (CollUtil.isEmpty(messages)) {
            return List.of();
        }
        if (summary == null) {
            return messages;
        }
        List<ChatMessage> result = new ArrayList<>();
        result.add(summaryService.decorateIfNeeded(summary));
        result.addAll(messages);
        return result;
    }
}

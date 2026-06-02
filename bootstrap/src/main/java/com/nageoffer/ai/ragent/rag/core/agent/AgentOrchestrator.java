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

import com.nageoffer.ai.ragent.rag.service.pipeline.StreamChatContext;
import com.nageoffer.ai.ragent.rag.service.pipeline.StreamChatPipeline;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Agent 模式编排器
 * 根据配置决定使用传统管道还是 Agent 模式管道
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AgentOrchestrator {

    private final AgentProperties agentProperties;
    private final StreamChatPipeline simplePipeline;
    private final AgentPipeline agentPipeline;

    public void execute(StreamChatContext ctx) {
        if (!"agent".equalsIgnoreCase(agentProperties.getMode())) {
            simplePipeline.execute(ctx);
            return;
        }

        log.info("使用 Agent 模式处理请求，taskId：{}", ctx.getTaskId());
        AgentContext agentCtx = AgentContext.builder()
                .question(ctx.getQuestion())
                .conversationId(ctx.getConversationId())
                .taskId(ctx.getTaskId())
                .userId(ctx.getUserId())
                .deepThinking(ctx.isDeepThinking())
                .callback(ctx.getCallback())
                .build();
        agentPipeline.execute(agentCtx);
    }
}

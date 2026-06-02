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

import com.nageoffer.ai.ragent.framework.convention.ChatMessage;
import com.nageoffer.ai.ragent.infra.chat.StreamCallback;
import com.nageoffer.ai.ragent.rag.core.rewrite.RewriteResult;
import com.nageoffer.ai.ragent.rag.dto.SubQuestionIntent;
import lombok.Builder;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * Agent 模式管道上下文，随 AgentPipeline 各阶段累加状态
 */
@Data
@Builder
public class AgentContext {

    // ---- 不可变入参 ----
    private String question;
    private String conversationId;
    private String taskId;
    private String userId;
    private boolean deepThinking;
    private StreamCallback callback;

    // ---- 管道中段产出 ----
    private List<ChatMessage> history;
    private RewriteResult rewriteResult;
    private List<SubQuestionIntent> subIntents;

    // ---- ReAct 循环累积 ----
    @Builder.Default
    private List<AgentStep> steps = new ArrayList<>();

    @Builder.Default
    private StringBuilder kbContext = new StringBuilder();

    @Builder.Default
    private StringBuilder mcpContext = new StringBuilder();

    // ---- 生成与审查 ----
    private String draftAnswer;
    private String criticFeedback;
}

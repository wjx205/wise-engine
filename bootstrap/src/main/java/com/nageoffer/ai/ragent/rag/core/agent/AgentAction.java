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

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * Agent 可执行的动作类型
 */
@Getter
@RequiredArgsConstructor
public enum AgentAction {

    SEARCH_KB("search_knowledge_base", "搜索知识库"),
    CALL_MCP("call_mcp_tool", "调用业务工具"),
    FINISH("finish", "完成任务");

    private final String code;
    private final String label;

    public static AgentAction fromCode(String code) {
        if (code == null) return null;
        for (AgentAction action : values()) {
            if (action.code.equalsIgnoreCase(code)) return action;
        }
        return null;
    }
}

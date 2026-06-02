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

import com.nageoffer.ai.ragent.framework.convention.Result;
import com.nageoffer.ai.ragent.framework.web.Results;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequiredArgsConstructor
public class AgentModeController {

    private final AgentProperties agentProperties;

    @GetMapping("/agent/mode")
    public Result<Map<String, String>> getMode() {
        return Results.success(Map.of("mode", agentProperties.getMode()));
    }

    @PostMapping("/agent/mode")
    public Result<Map<String, String>> setMode(@RequestParam String mode) {
        if (!"simple".equals(mode) && !"agent".equals(mode)) {
            return Results.success(Map.of("mode", agentProperties.getMode(), "error", "仅支持 simple 或 agent"));
        }
        agentProperties.setMode(mode);
        return Results.success(Map.of("mode", agentProperties.getMode(), "switched", "true"));
    }
}

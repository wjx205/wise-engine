<p align="center">
  <h1 align="center">智知引擎 · WiseEngine</h1>
  <p align="center"><strong>具备多 Agent 协作推理与混合记忆的企业级 RAG 平台</strong></p>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Java-17-0D9488?style=flat-square&logo=openjdk" />
  <img src="https://img.shields.io/badge/Spring%20Boot-3.5.7-0D9488?style=flat-square&logo=springboot" />
  <img src="https://img.shields.io/badge/React-18-0D9488?style=flat-square&logo=react" />
  <img src="https://img.shields.io/badge/license-Apache--2.0-0D9488?style=flat-square" />
</p>

---

## 项目简介

智知引擎是一个企业级 Agentic RAG（检索增强生成）平台，覆盖从文档入库、知识检索到智能问答的完整链路。

与传统的单次 RAG 管道不同，本项目引入了 **ReAct 多 Agent 协作推理** 和 **Mem0 风格混合记忆系统**，让 AI 助手不仅能回答问题，更能像人一样**逐步思考、调用工具、自我纠错**，并在多轮对话中**记住用户的关键信息和偏好**。

## 核心亮点

| 模块 | 能力 |
|---|---|
| 🧠 **多 Agent 协作** | ReAct 推理循环（Think → Act → Observe → Reflect）+ Critic 审查 Agent 事实核查与自纠错 |
| 💾 **混合记忆系统** | 短期滑动窗口 + 长期向量语义检索，参考 Mem0 设计，跨对话记忆召回 |
| 🔍 **多路检索** | 意图定向 + 全局向量检索双通道并行，去重重排兼顾精准与召回 |
| 🎯 **意图识别** | 三级意图树（领域→类别→主题），置信度不足主动引导澄清 |
| 🔧 **MCP 工具集成** | 非知识类意图自动提取参数调用业务工具（天气、销售、工单等） |
| ⚡ **模型引擎** | 多模型路由、首包探测、断路器熔断、自动降级 |
| 📊 **全链路追踪** | AOP 可观测性，每步耗时与状态可追溯 |
| 🎨 **现代化前端** | React 18 + TypeScript，Agent 推理过程实时可视化 |

## 架构概览

```
用户提问 → Query 改写 → 意图识别 → [ReAct 循环]
                                        ├─ Think: Agent 决策下一步
                                        ├─ Act:  搜索知识库 / 调用 MCP 工具
                                        ├─ Observe: 收集结果
                                        └─ Reflect: 积累证据
                                    → Critic 审查 → 流式输出最终答案
                                    
记忆系统 (并行):
├─ 短期: 最近 N 轮对话 (滑动窗口)
├─ 长期: 向量语义检索历史记忆 (pgvector HNSW)
└─ 摘要: LLM 对话摘要压缩
```

## 技术栈

**后端**: Java 17 · Spring Boot 3.5.7 · MyBatis-Plus · PostgreSQL + pgvector · Redis · RocketMQ · Sa-Token

**前端**: React 18 · TypeScript · Vite 5 · TailwindCSS · Radix UI · Zustand · React Markdown

**AI 模型**: 支持阿里云百炼 / 硅基流动 / Ollama 本地模型，统一接口适配

## 快速开始

### 环境要求

- Java 17+
- Node.js 18+
- Docker & Docker Compose
- Maven 3.9+

### 1. 启动基础设施

```bash
# 启动 PostgreSQL (pgvector) + Redis + RocketMQ + RustFS
docker compose -f resources/docker/rocketmq-stack-5.2.0.compose.yaml up -d
docker compose -f resources/docker/lightweight/milvus-stack-2.6.6.compose.yaml up -d
```

### 2. 初始化数据库

```bash
psql -U postgres -d ragent < resources/database/schema_pg.sql
```

### 3. 配置 API Key

```bash
export API_KEY=your_bailian_api_key
export SiliconFlow_API_KEY=your_siliconflow_api_key
```

### 4. 启动后端

```bash
mvn install -DskipTests
java -jar bootstrap/target/bootstrap-0.0.1-SNAPSHOT.jar &
java -jar mcp-server/target/mcp-server-0.0.1-SNAPSHOT.jar &
```

### 5. 启动前端

```bash
cd frontend && npm install && npm run dev
```

浏览器打开 `http://localhost:5173`，默认账号 `admin / admin`。

## 项目结构

```
ragent
├── bootstrap/        # Spring Boot 主应用 (端口 9090)
├── framework/        # 基础设施层 (缓存、异常、幂等、MQ、Trace)
├── infra-ai/         # AI 模型抽象层 (多模型路由、熔断、流式)
├── mcp-server/       # MCP 协议服务端 (端口 9099)
├── frontend/         # React 前端 (端口 5173)
└── resources/
    ├── database/     # SQL 迁移脚本
    └── docker/       # Docker Compose 配置
```

## 致谢

本项目部分模块参考了 [Ragent AI](https://github.com/nageoffer/ragent)（Apache 2.0）的工程架构。

---

<p align="center"><sub>Built with ❤️ by <a href="https://github.com/wjx205">@wjx205</a></sub></p>

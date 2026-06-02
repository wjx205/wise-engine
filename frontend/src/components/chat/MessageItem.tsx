import * as React from "react";
import { Brain, ChevronDown, Cpu, Search, Wrench, CheckCircle2 } from "lucide-react";

import { FeedbackButtons } from "@/components/chat/FeedbackButtons";
import { MarkdownRenderer } from "@/components/chat/MarkdownRenderer";
import { ThinkingIndicator } from "@/components/chat/ThinkingIndicator";
import { cn } from "@/lib/utils";
import type { AgentStep, Message } from "@/types";

interface MessageItemProps {
  message: Message;
  isLast?: boolean;
}

export const MessageItem = React.memo(function MessageItem({ message, isLast }: MessageItemProps) {
  const isUser = message.role === "user";
  const showFeedback =
    message.role === "assistant" &&
    message.status !== "streaming" &&
    message.id &&
    !message.id.startsWith("assistant-");
  const isThinking = Boolean(message.isThinking);
  const [thinkingExpanded, setThinkingExpanded] = React.useState(false);
  const hasThinking = Boolean(message.thinking && message.thinking.trim().length > 0);
  const hasContent = message.content.trim().length > 0;
  const isWaiting = message.status === "streaming" && !isThinking && !hasContent;
  const [agentExpanded, setAgentExpanded] = React.useState(true);
  const hasAgentSteps = Boolean(message.agentSteps && message.agentSteps.length > 0);

  const renderActionIcon = (action: string) => {
    if (action.includes("搜索") || action.includes("SEARCH")) {
      return <Search className="h-3.5 w-3.5 text-amber-600" />;
    }
    if (action.includes("工具") || action.includes("MCP")) {
      return <Wrench className="h-3.5 w-3.5 text-indigo-600" />;
    }
    if (action.includes("完成") || action.includes("FINISH")) {
      return <CheckCircle2 className="h-3.5 w-3.5 text-emerald-600" />;
    }
    return <Cpu className="h-3.5 w-3.5 text-slate-600" />;
  };

  if (isUser) {
    return (
      <div className="flex">
        <div className="user-message">
          <p className="whitespace-pre-wrap break-words">{message.content}</p>
        </div>
      </div>
    );
  }

  const thinkingDuration = message.thinkingDuration ? `${message.thinkingDuration}秒` : "";
  return (
    <div className="group flex">
      <div className="min-w-0 flex-1 space-y-4">
        {isThinking ? (
          <ThinkingIndicator content={message.thinking} duration={message.thinkingDuration} />
        ) : null}
        {!isThinking && hasThinking ? (
          <div className="overflow-hidden rounded-lg border border-[#99F6E4] bg-[#CCFBF1]">
            <button
              type="button"
              onClick={() => setThinkingExpanded((prev) => !prev)}
              className="flex w-full items-center gap-2 px-4 py-3 text-left transition-colors hover:bg-[#99F6E4]/30"
            >
              <div className="flex flex-1 items-center gap-2">
                <div className="flex h-7 w-7 items-center justify-center rounded-lg bg-[#99F6E4]">
                  <Brain className="h-4 w-4 text-[#0F766E]" />
                </div>
                <span className="text-sm font-medium text-[#0F766E]">深度思考</span>
                {thinkingDuration ? (
                  <span className="rounded-full bg-[#99F6E4] px-2 py-0.5 text-xs text-[#0F766E]">
                    {thinkingDuration}
                  </span>
                ) : null}
              </div>
              <ChevronDown
                className={cn(
                  "h-4 w-4 text-[#0D9488] transition-transform",
                  thinkingExpanded && "rotate-180"
                )}
              />
            </button>
            {thinkingExpanded ? (
              <div className="border-t border-[#99F6E4] px-4 pb-4">
                <div className="mt-3 whitespace-pre-wrap text-sm leading-relaxed text-[#115E59]">
                  {message.thinking}
                </div>
              </div>
            ) : null}
          </div>
        ) : null}
        {hasAgentSteps ? (
          <div className="overflow-hidden rounded-lg border border-purple-200 bg-purple-50">
            <button
              type="button"
              onClick={() => setAgentExpanded((prev) => !prev)}
              className="flex w-full items-center gap-2 px-4 py-3 text-left transition-colors hover:bg-purple-100"
            >
              <div className="flex flex-1 items-center gap-2">
                <div className="flex h-7 w-7 items-center justify-center rounded-lg bg-purple-200">
                  <Cpu className="h-4 w-4 text-purple-700" />
                </div>
                <span className="text-sm font-medium text-purple-700">Agent 推理过程</span>
                <span className="rounded-full bg-purple-200 px-2 py-0.5 text-xs text-purple-700">
                  {message.agentSteps!.length} 步
                </span>
              </div>
              <ChevronDown
                className={cn(
                  "h-4 w-4 text-purple-500 transition-transform",
                  agentExpanded && "rotate-180"
                )}
              />
            </button>
            {agentExpanded ? (
              <div className="border-t border-purple-200 px-4 pb-3">
                {message.agentSteps!.map((step: AgentStep) => (
                  <div key={step.iteration} className="mt-3 rounded-md bg-white p-3 border border-purple-100">
                    <div className="flex items-center gap-2 mb-1.5">
                      <span className="text-xs font-mono font-bold text-purple-600">
                        第 {step.iteration} 步
                      </span>
                      <span className={cn(
                        "inline-flex items-center gap-1 rounded-full px-2 py-0.5 text-xs font-medium",
                        step.action.includes("搜索") ? "bg-amber-100 text-amber-700" :
                        step.action.includes("工具") ? "bg-indigo-100 text-indigo-700" :
                        step.action.includes("完成") ? "bg-emerald-100 text-emerald-700" :
                        "bg-slate-100 text-slate-700"
                      )}>
                        {renderActionIcon(step.action)}
                        {step.action}
                      </span>
                    </div>
                    {step.thought ? (
                      <p className="text-xs text-slate-600 mb-1.5 leading-relaxed">
                        <span className="font-medium">思考：</span>{step.thought}
                      </p>
                    ) : null}
                    {step.resultSummary ? (
                      <p className="text-xs text-slate-500 leading-relaxed truncate">
                        <span className="font-medium">结果：</span>{step.resultSummary}
                      </p>
                    ) : null}
                  </div>
                ))}
              </div>
            ) : null}
          </div>
        ) : null}
        <div className="space-y-2">
          {isWaiting ? (
            <div className="ai-wait" aria-label="思考中">
              <span className="ai-wait-dots" aria-hidden="true">
                <span className="ai-wait-dot" />
                <span className="ai-wait-dot" />
                <span className="ai-wait-dot" />
              </span>
            </div>
          ) : null}
          {hasContent ? <MarkdownRenderer content={message.content} /> : null}
          {message.status === "error" ? (
            <p className="text-xs text-rose-500">生成已中断。</p>
          ) : null}
          {showFeedback ? (
            <FeedbackButtons
              messageId={message.id}
              feedback={message.feedback ?? null}
              content={message.content}
              alwaysVisible={Boolean(isLast)}
            />
          ) : null}
        </div>
      </div>
    </div>
  );
});

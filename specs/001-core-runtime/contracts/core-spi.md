# Contract: kuul-core 内部接口（SPI）

**Spec**: FR-004、FR-006 ~ FR-016、FR-030、FR-035 · **宪章**：III（kuul-core 不依赖 Spring AI）、V（单一 Tool 管线）

这些接口是模块之间的契约。全部位于 `kuul-core`，只使用 JDK + Jackson `JsonNode` + SLF4J 类型。
签名为示意，实现时以编译通过为准，但**语义不可改**。

```java
package io.kuul.core.provider;
public interface ProviderService {
    /** 只做协议转换。返回的 toolCalls 交给 ToolExecutor，绝不在此执行。失败抛 ProviderException。 */
    ProviderResponse chat(ProviderRequest request);
}
public interface ProviderRegistry { ProviderService get(String name); Set<String> names(); }

package io.kuul.core.tool;
public interface KuulTool {
    ToolSpec spec();                                   // name, description, inputSchema, risk, source
    ToolResult execute(JsonNode input, ToolContext ctx); // 只能被 ToolExecutor 调用
}
public interface ToolRegistry { Optional<KuulTool> find(String name); List<ToolSpec> all(); }
public interface PolicyGuard { PolicyDecision check(Profile profile, ToolSpec tool); }   // allow / deny(reason)
public interface SandboxChecker {
    SandboxDecision check(Profile profile, ToolSpec tool, JsonNode input);
    /** HTTP 重定向的每一跳都调用；规则与 check 中的域名校验相同。 */
    SandboxDecision checkRedirect(Profile profile, ToolSpec tool, java.net.URI target);
}

/** 唯一的 Tool 执行入口：a 查找 → b 授权 → c 校验 → d 执行 → e 记录 → f 回填。永不抛异常。 */
public final class ToolExecutor { public ToolResult execute(ToolCall call, ToolContext ctx) { … } }

package io.kuul.core.memory;
public interface MemoryService {
    /** 引擎唯一入口：返回该会话的历史（截断后）+ (profile, user) 的长期记忆文本。 */
    MemoryContext context(SessionRef session);
}
public interface LongTermMemory {
    void append(MemoryScope scope, String entry);
    String load(MemoryScope scope);
    List<String> recall(MemoryScope scope, String query, RecallMode mode);   // 核心阶段只支持 KEYWORD
    void truncateIfNeeded(MemoryScope scope);
}

package io.kuul.core.session;
public interface SessionStore {
    Session create(String profile, String channel, String userId);
    Optional<Session> find(String sessionId);
    Optional<Session> findActive(String channel, String userId, String profile);
    void append(String sessionId, List<Message> messages);   // 实时落库
    void archive(String sessionId);
    int archiveIdleBefore(Instant cutoff);
}

package io.kuul.core.audit;
public interface AuditSink { void write(AuditEvent event); }        // 先 Redactor 后写
public interface LlmCallRecorder { void record(LlmCall call); }
public interface ToolInvocationRecorder { void record(ToolInvocation inv); }

package io.kuul.core.agent;
public interface AgentService { AgentResponse process(AgentRequest request); }   // CLI 与 REST 的共同入口
```

不变量（测试必须覆盖）：

1. 除 `ToolExecutor` 外，任何生产代码都不调用 `KuulTool.execute`（`verify.sh` 可加静态守卫）。
2. `ToolExecutor.execute` 对每次调用恰好调用一次 `ToolInvocationRecorder.record` 和一次 `AuditSink.write`，无论成败。
3. `ProviderService.chat` 每次调用恰好产生一条 `LlmCall`（成功或失败）。
4. `ReActLoop` 不向外抛出任何异常；Provider 故障转为 `StopReason.PROVIDER_ERROR`。

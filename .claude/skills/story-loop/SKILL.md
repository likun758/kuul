---
name: story-loop
description: Run one kuul User Story (US-1 … US-5) as a bounded, test-first loop that ends with an independent review, a demo and an updated state file. Use when the user says "start US-N", "continue the story", "/story-loop US-N", or asks to implement a Story from the AI programming guide.
---

# Story loop

One invocation drives one User Story from its first task to a reviewed, demo-ready state. The loop's design and reasoning are in `docs/loop/LoopEngineering.md` §3.1. This file is the procedure.

Argument: the Story id, e.g. `US-2`. If none is given, take the next one from `docs/loop/STATE.md`.

## 0. Gate: may this Story start?

Read `docs/loop/STATE.md`. Stop and tell the user if:
- a Story this one depends on is not ✅ (order: US-1 → US-2 → (US-3 ∥ US-4) → US-5);
- the preparation phase is not done (`.specify/memory/constitution.md`, `spec.md`, `plan.md` missing);
- there is uncommitted work from another task.

## 1. Load context (every time, even mid-Story)

The agent forgets; the repo remembers. Re-read, in this order:
1. `docs/loop/STATE.md`
2. `.specify/memory/constitution.md` (or CLAUDE.md principles C1–C8)
3. The Story's section in `spec.md` / `plan.md`, and §4 of `docs/init/AIProgrammingGuide.md` (modules, tasks, **easy mistakes**, acceptance)
4. The code changed most recently in the Story's modules

Write the Story's task list with the app's task list tool. Each task touches 1–2 files. Put the Story's "easy mistakes" into the notes of the task they apply to.

## 2. Inner loop, per task

```
write the failing test → run it, see it fail for the right reason
→ implement → ./mvnw -q -pl <module> -am test
→ scripts/verify.sh --fast
→ green? next task : fix and repeat
```

Rules:
- **Tests first.** ReAct branches use the scripted mock provider; LLM and HTTP use WireMock. Never call a real model in tests.
- **Budget: 3 attempts per task.** If a task is still red after the third fix, stop the loop. Write what failed and what you tried into STATE.md under "在途工作" and ask the user. Do not loosen a test to make it pass.
- **Never weaken a guard.** If `verify.sh` or a principle blocks you and you think the principle is wrong, stop and tell the user. The constitution is not yours to change.
- **Design drift.** If the code needs to differ from `docs/init/TechnicalSolution.md`, stop and propose the doc change first.
- **Scope.** Anything from the extension phase (CLAUDE.md "核心阶段不做") is out, even if it's one line. Leave only the extension points in §13.3.
- **Boot 4 / Spring AI 2.x.** Look up the current API before writing it; a compile error usually means an old API.

## 3. Story exit: independent checks

All four must pass before the Story counts as done:

1. `scripts/verify.sh`: full run, including Maven verify. Paste the summary line.
2. **Review by a different agent.** Launch the `kuul-reviewer` subagent on the Story's diff. A `VERDICT: BLOCK` sends you back to step 2 for the findings it lists; then review again. Two BLOCKs in a row on the same finding → stop and ask the user.
3. **Demo.** Run the Story's demo from `docs/init/RequirementAnalysis.md` for real (US-1 runs Demo 0, `Demo0ProviderE2ETest`), and the E2E test. Real-key smoke tests need `DEEPSEEK_API_KEY` and `MOONSHOT_API_KEY`; for US-1 both providers must pass before tag `us-1`. If a key is not set, say that smoke test was skipped. Do not claim it passed.
4. **Records really land.** For US-2 onward, open the audit JSONL / SQLite and show that `llm_call` and `tool_call` records exist for the demo run.

## 4. Close the loop

1. Update `docs/loop/STATE.md`: Story status, stable point, new decisions, new pitfalls (only ones that will bite again), next step.
2. Report to the user: what changed, the verify summary, the reviewer verdict, the demo result, and anything skipped or unverified.
3. **Ask before committing.** The user decides when to commit, tag `us-N`, push and open a PR. Never do these on your own, even at the end of a green Story.

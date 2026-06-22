# Butler

> Personal AI agent — finance, memory, self-evolution, and autonomous task execution.
> Built in Clojure (Babashka). Zero JVM. ~2ms startup. Inspired by [Hermes Agent](https://hermes-agent.nousresearch.com/).

## Architecture

```
┌─────────────────────────────────────────────────────────┐
│                    Gateways                              │
│   CLI │ REPL │ Web GUI │ Telegram │ MCP Server           │
└─────────────────────┬───────────────────────────────────┘
                      │
┌─────────────────────▼───────────────────────────────────┐
│                   Agent Loop                             │
│   Context Assembly → LLM Router → Tool Dispatch → Memory │
└──┬──────────┬──────────┬──────────┬─────────────────────┘
   │          │          │          │
┌──▼──┐  ┌───▼───┐  ┌───▼───┐  ┌──▼──────────┐
│Router│  │ Tools │  │Memory │  │   Skills     │
│3 LLMs│  │ 11    │  │SQLite │  │ Auto-gen     │
│failov│  │built-in│  │ FTS5  │  │ from traces  │
└──────┘  └───────┘  └───────┘  └─────────────┘
```

## Capabilities

### Financial Engine

Rule-based affordability against your full financial picture.

```
discretionary = balance - debt - expenses - (expenses × reserve_months)

if discretionary >= amount → approved (with headroom)
else → declined (with shortfall + options)
```

```bash
$ ./butler 5000
✓ Approved — $5000 fits within discretionary budget.
  Remaining headroom: $29600

$ ./butler 99999
✗ Not now — $99999 exceeds available discretionary funds.
  Shortfall: $49999
```

### Multi-Provider LLM Router

Three providers with automatic failover and priority-based routing:

| Priority | Provider | Models |
|----------|----------|--------|
| 1 | Naraya Router | deepseek-v4-flash-naraya |
| 2 | OpenRouter | claude-sonnet-4, gpt-4o, llama-3-70b |
| 3 | Ollama (local) | deepseek-coder-v2, qwen2, llama-3 |

### Persistent Memory (SQLite FTS5)

Full-text search across sessions, messages, durable facts, and skills. Porter tokenizer for fuzzy matching.

```bash
$ ./butler search "debt repayment"
  [2026-06-20T...] Discussed GXS loan restructuring...
  [2026-06-18T...] Calculated runway with current burn rate...
```

### Skill System

Auto-generates reusable skills from execution traces. Skills are procedural memory — prompt fragments that capture successful task patterns.

```bash
$ ./butler skills
  debt-analysis — Skill for: analyzing debt repayment options
  budget-review — Skill for: monthly budget review
```

### Self-Evolution

Analyzes execution traces, proposes skill improvements via LLM, validates against guardrails, and saves evolved versions.

```bash
$ ./butler evolve
Evolution complete: {:existing-skill-count 3, :analyzable-trace-count 5, :evolutions [...]}
```

### Sub-Agent Delegation

Spawn isolated Babashka processes for parallel work. Each sub-agent gets its own conversation context.

```clojure
(delegate/spawn-parallel
  [{:query "Research best savings accounts in Singapore"}
   {:query "Calculate compound interest on $10k over 5 years"}])
```

### Cron Scheduler

Recurring tasks with simple cron expressions:

```clojure
(scheduler/register-task!
  {:name "daily-summary"
   :cron "daily at 08:00"
   :action (fn [] (agent/process nil "Give me my daily financial summary"))})
```

### Profile Isolation

Each profile has independent config, memory, sessions, and skills:

```
.butler/profiles/
├── default/
│   ├── profile.edn
│   ├── memory.db
│   ├── skills/
│   └── traces/
└── work/
    ├── profile.edn
    ├── memory.db
    └── ...
```

## Tools (Built-in)

| Tool | Category | Description |
|------|----------|-------------|
| `can_afford` | finance | Check if a purchase is affordable |
| `financial_summary` | finance | Full financial snapshot |
| `shell` | system | Execute shell commands |
| `read_file` | file | Read file contents |
| `write_file` | file | Write file contents |
| `search_memory` | memory | FTS5 search past conversations |
| `store_memory` | memory | Store durable facts |
| `list_tools` | system | List available tools |
| `read_config` | system | Read current config |
| `echo` | system | Testing tool |
| `delegate` | system | Spawn sub-agent |

## CLI Reference

```bash
./butler                         # Interactive REPL
./butler gui                     # Web GUI (opens browser)
./butler <amount>                # Affordability check
./butler ask <question>          # LLM-powered question
./butler search <query>          # Memory search
./butler skills                  # List skills
./butler evolve                  # Trigger self-evolution
./butler memory                  # Memory statistics
./butler providers               # List LLM providers
./butler models                  # List available models
./butler gateway telegram        # Start Telegram bot
./butler help                    # Show commands
```

### Web GUI

```bash
$ ./butler gui
Butler GUI running at http://localhost:3000
# Opens browser automatically
```

HTMX-powered chat interface. No JavaScript frameworks, no build step, no npm.

### MCP Server

```bash
$ bb src/butler/mcp_server.clj
# Exposes can_afford and financial_summary as MCP tools
# Use with Claude, Cursor, or any MCP-compatible client
```

## Development

### REPL-Driven Workflow

```bash
# Start nREPL server
bb task nrepl

# Connect from Calva, CIDER, or Cursive on port 1667
# In the REPL:
(require '[butler.dev :as dev])
(dev/init!)           # Initialize system
(dev/test-tool "can_afford" {:amount 500})  # Test live
(dev/reload!)         # Hot-reload after editing
```

### Spec Validation

All data boundaries validated with `clojure.spec`:

```clojure
(specs/validate! ::specs/tool tool-map)       # Throws on invalid
(specs/valid? ::specs/config my-config)       # Boolean check
(specs/conform-or-error ::specs/messages msgs) # {:ok data} or {:error reason}
```

### State Management

All mutable state is explicit, atomic, and documented:

| Atom | Module | Purpose |
|------|--------|---------|
| `tools/registry` | tools | Tool definitions |
| `tools/execution-history` | tools | Call logs for evolution |
| `router/providers` | router | LLM provider configs |
| `router/model->provider-cache` | router | Resolution cache |
| `scheduler/schedules` | scheduler | Cron tasks |
| `scheduler/running` | scheduler | Loop control |
| `gateways/gateways` | gateways | Gateway registry |

Everything else is immutable data flowing through pure functions.

## Configuration

Edit `butler.edn`:

```clojure
{:accounts
 {:checking {:balance 50000}
  :liabilities {:monthly-debt 2000}
  :expenses {:upcoming [1500 800 300 2000]}}
 :rules
 {:emergency-reserve-months 3}
 :providers
 {:naraya {:base-url "https://router.naraya.ai/v1"
           :key-env "NARAYA_API_KEY"
           :priority 1
           :models #{:deepseek-v4-flash-naraya}}}
 :profile "default"}
```

Environment variables:
- `BUTLER_CONFIG` — config file path (default: `butler.edn`)
- `BUTLER_DATA` — data directory (default: `.butler/`)
- `BUTLER_PORT` — web GUI port (default: `3000`)
- `NARAYA_API_KEY` — LLM API key
- `OPENROUTER_API_KEY` — OpenRouter API key
- `TELEGRAM_BOT_TOKEN` — Telegram bot token

## Requirements

- [Babashka](https://babashka.org/) v1.12+
- Python 3 (for SQLite FTS5 bridge only)

## Why Clojure

- **Homoiconicity** — code is data, AI agents manipulate it trivially
- **Immutability** — no race conditions, no hidden mutations, first-run correctness
- **REPL** — millisecond feedback loop, inject and test without restart
- **Babashka** — single binary, ~2ms startup, zero JVM overhead
- **Spec** — structural validation without type gymnastics

## License

MIT

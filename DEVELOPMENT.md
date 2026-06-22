# Butler Development Workflow

## REPL-Driven Development

Butler is designed for live, interactive development using a connected REPL.

### Quick Start

```bash
# Start nREPL server
bb task nrepl

# Connect from your editor (Emacs/CIDER, Calva, Cursive)
# Port: 1667

# In the REPL, initialize the system
(require '[butler.dev :as dev])
(dev/init!)

# Test a tool live
(dev/test-tool "can_afford" {:amount 500})

# Hot-reload after editing source
(dev/reload!)
```

### The Feedback Loop

1. **Write** — Edit a function in your editor
2. **Inject** — Send the definition to the REPL (C-c C-c in CIDER)
3. **Test** — Call the function with sample data
4. **Verify** — Check the result immediately
5. **Iterate** — Modify and repeat without restarting

This cycle takes **milliseconds**, not seconds.

## Spec Validation

All data boundaries are validated using `clojure.spec`:

```clojure
(require '[butler.specs :as specs])

;; Validate a tool definition
(specs/validate! ::specs/tool {:name "echo" ...})

;; Check if data is valid
(specs/valid? ::specs/config my-config)

;; Get detailed error on invalid data
(specs/conform-or-error ::specs/messages messages)
```

## MCP Integration (Future)

To enable autonomous AI agents to use your REPL:

1. Install `clojure-mcp` or `repl-agent`
2. Configure your AI tool (Cursor, Claude, etc.) to use the MCP bridge
3. The agent can now:
   - Inject code into your running REPL
   - Execute tests automatically
   - Read stack traces and self-correct
   - Verify fixes before declaring success

## Immutability Guarantees

Butler uses **explicit state management** with atoms:

- **Tools registry** — `(atom {})` — immutable map, swapped atomically
- **Execution history** — `(atom [])` — append-only, no mutation
- **Memory** — SQLite via Python bridge, externalized state
- **Router providers** — `(atom {})` — registered at startup, rarely changed

All data passed between functions is **immutable**. If you pass a config map to 50 functions, it returns unchanged. Race conditions are structurally impossible.

### State Mutation Points (Explicit Only)

| Atom | Purpose | Mutation Pattern |
|------|---------|------------------|
| `tools/registry` | Tool definitions | `swap!` on `register!` |
| `tools/execution-history` | Tool call logs | `swap!` with `conj` |
| `router/providers` | LLM provider configs | `swap!` on `register-provider!` |
| `router/model->provider-cache` | Model resolution cache | `swap!` with `assoc` |
| `scheduler/schedules` | Cron tasks | `swap!` on `register-task!` |
| `gateways/gateways` | Gateway registry | `swap!` on `register-gateway!` |
| `dev/system` | Dev REPL state | `reset!` on `init!` |

All mutations are **atomic**, **synchronous**, and **thread-safe**.

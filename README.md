# Butler

> Personal AI butler — finance, life coaching, and agent infrastructure.
> *"Can we afford this?"* — answered in real-time, against your full financial picture.

Personal finance AI butler. A rule engine that knows your checking balance, debt obligations, upcoming expenses, and emergency reserve — and answers one question: **can I afford this?**

```
$ ./butler 5000
✓ Approved — $5000 fits within discretionary budget.
  Remaining headroom: $29600

$ ./butler 99999
✗ Not now — $99999 exceeds available discretionary funds.
  Shortfall: $49999
  Options: defer, reduce amount, or reallocate from another category.
```

## Usage

### Quick check
```bash
./butler <amount>
```

### Interactive REPL
```bash
./butler
── Butler ──
Ask me: check <amount>, balance, summary, txn, history, help
> check 25000
✓ Approved — $25000 fits within discretionary budget.
  Remaining headroom: $4600
> summary
── Financial Snapshot ──
  Checking:         $50000
  Monthly debt:     $2000
  Upcoming (30d):   $4600
  Emergency fund:   $13800
  Discretionary:    $29600
────────────────────────
```

### Natural language (AI-powered)
```bash
./butler
> ask can I afford a $25000 car?
Yes, you can comfortably afford a $25,000 car. After the purchase,
you'll still have $4,600 remaining in your discretionary funds.
```

The `ask` command sends your question + current financial snapshot to an LLM (via Naraya router). The LLM uses `can_afford` and `financial_summary` as tools to answer accurately.

Requires `NARAYA_API_KEY` env var. Model: `deepseek-v4-flash-naraya`.

### MCP Server (AI agent mode)
```bash
bb src/butler/mcp_server.clj
```
Lets LLMs (Claude, etc.) use `can_afford` and `financial_summary` as tools.

## Configuration

Edit `butler.edn`:

```clojure
{:accounts
 {:checking {:balance 50000}
  :liabilities {:monthly-debt 2000}
  :expenses {:upcoming [1500 800 300 2000]}}
 :rules
 {:emergency-reserve-months 3}}
```

Set `BUTLER_CONFIG` env var to use a different path.

## How It Works

```
discretionary = balance - monthly_debt - upcoming_30d_expenses - (upcoming × 3)

if discretionary >= purchase_amount → approved
else → declined with shortfall
```

Three inputs. One boundary. One boolean output. Exactly as described in [the design doc](https://blog.nurazhar.com/financial-butler.html).

## Why This Exists

> The only reason it doesn't exist is that the people who could build it (engineers) are busy building fintech products for venture capital, and the people who need it (everyone else) can't build it themselves.

Built with [Babashka](https://babashka.org/). No external dependencies.

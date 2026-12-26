# 4. Write rules

Rules are your logic. Copy `rules.example.txt` to `profiles/main/rules.txt` and edit it in Notepad. One rule per line, most
important first. Lines starting with `#` are notes.

    when CONDITIONS do ACTIONS every TIME

## Examples

    # No army: train soldiers and use a speed-up if there is one
    when army < 1 do train_soldiers, use_speedup every 10m

    # Army not full and enough money
    when army < army_max and money > 50K do train_airplanes every 30m

    # The barracks looks idle, and no event banner is in the way
    when see barracks_idle and not see event_banner do train_soldiers every 5m

## Conditions

| Write | Meaning |
|---|---|
| `army < 1` | A reading compared with a number. Also `<=`, `>`, `>=`, `=`, `!=` |
| `money > 50K` | `K`, `M`, `B` and `T` work |
| `army < army_max` | Two readings compared |
| `see barracks_idle` | That picture is on the screen |
| `not see event_banner` | That picture is not on the screen |

Join conditions with `and`. There is no `or`: write two rules.

## Actions and time

- Separate actions with commas. They run in order, and if one gives up, the rest are skipped.
- `every` is the shortest time before the rule may run again: `30s`, `10m`, `2h`. Without it, 5 minutes.

## How the bot chooses

1. A `stop` picture ends the bot.
2. On the main screen, the first rule that is true on two looks in a row runs. Two looks guard against a
   misread number.
3. If no rule runs, it taps the first numbered picture it sees, such as `10_help`.

A misspelt name or a mistake in a rule is reported with its line number, and the bot does not start.

Next: [Run it](5-run.md)

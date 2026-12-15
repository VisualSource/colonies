# Guard rules stay as `instanceof Guard` outside the job package

Code outside `dev.minecp.job` checks `instanceof Guard` on purpose. We keep it that way and don't turn each check into a `Job` method. Guard is our only military job: one final class, with knight, ranger and druid as types inside it. The checks are the mod's rules for guards, not general job behaviour: the security ratio, mourning, raid losses, help range, not seeking a healer, a hostile player being allowed to hit them. A `Job` hook for each would add about eight methods that only Guard overrides. That makes `Job` wider without making it deeper.

## Considered Options

- **Use `sleepsAtNight()` for the three night-duty checks** (`Routine.asleep`, `Happiness.sleep`, `Meal`). Rejected: `NetherWorker` also returns false while it is walking back from a trip. So the hook means "won't go to bed right now", not "on night duty", and swapping it in would count a returning nether worker as rested.
- **Add an `onNightDuty()` hook, or one hook per guard rule.** Rejected: only Guard would implement them.

Revisit this if a second military job is added that should follow the same rules.

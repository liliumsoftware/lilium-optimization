---
description: >-
  Cancel a lilium-optimization run, or interrupt it to get the best plans so far, from any thread or with a time budget.
---

# Cancellation and interruption

<p class="lead">Every algorithm extends <code>BaseAlgorithm</code>, which holds two flags that any thread may raise.</p>

| Call          | Effect                                                                                                           |
|---------------|------------------------------------------------------------------------------------------------------------------|
| `cancel()`    | the next check inside a search loop throws `CancelException`; the run is aborted and its result discarded        |
| `interrupt()` | improvement algorithms stop at the next step and return their best plans so far; construction runs to completion |

Construction (Clarke-Wright, insertion) always completes, because stopping a merge pass half-way would leave
customers the fleet cannot cover. Improvement algorithms (local search, exchange, relocate, 2-opt*,
destroy-and-repair, merge, balance, k-medoids, ALNS) return a result that is never worse than their input, whenever
they are interrupted.

A Java thread interrupt of the planning thread counts as a cancel too, including while a zone-grouped run waits for
its groups on pool threads. Both signals are forwarded to nested algorithms: the local search inside exchange, the
insertion inside destroy-and-repair, the repair operators of ALNS.

## Time budgets

`BaseAlgorithmRunner#interrupt(Duration)` interrupts every algorithm the runner lists in `algorithms()` if more than
the given duration has passed since the runner was created, and does nothing otherwise. Call it periodically, for
example from a scheduled task, to enforce a wall-clock budget:

```java
ScheduledFuture<?> watchdog = scheduler.scheduleAtFixedRate(
        () -> runner.interrupt(Duration.ofSeconds(30)), 1, 1, TimeUnit.SECONDS);
try {
    runner.plan(depot, customers);
} finally {
    watchdog.cancel(false);
}
```

Combined with ALNS this gives an anytime search: plan, improve until the deadline, keep the best plans found.

## One set of instances per run

The flags are never reset, and they are scoped to the instance: cancelling stops every run in progress on that
instance. Create a fresh set of algorithm instances for every planning run that must be cancellable on its own, which
is what `BaseAlgorithmRunner` subclasses normally do.

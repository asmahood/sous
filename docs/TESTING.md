# Testing Sous

How tests in this repo are written. The aim is fast, deterministic tests that fail with a clear message instead of hanging. Most app tests run on the JVM under Robolectric, where **the test thread is the main thread**. Most of the rules below follow from that.

New and changed tests must follow this guide. #281 and #282 bring existing tests in line.

## The rules

### 1. Never block the main thread
- **No `runBlocking` in tests that touch the UI, a ViewModel or anything that posts to the main looper.** Under Robolectric, a `runBlocking` that waits for main-thread work deadlocks: the work can't run while the main thread is blocked. Use `runTest`.
- **No `Thread.sleep`, `CountDownLatch`, `Future.get()` or `withTimeout` waiting on real time.** Advance virtual time instead (`advanceUntilIdle()`, `advanceTimeBy()`, `runCurrent()`), or wait through the Compose rule (rule 4).
- `runBlocking` is fine in pure engine tests that never touch Android or the main looper.

### 2. Control the dispatchers
- **Production code never hard-codes `Dispatchers.IO` or `Dispatchers.Default`.** Inject a `CoroutineDispatcher` (or scope) so tests can pass a `TestDispatcher`. Code that switches to a real dispatcher runs on threads the test can't control, and that's where timing bugs come from.
- **Use one `TestCoroutineScheduler` per test.** Create test dispatchers from `testScheduler` (or after `Dispatchers.setMain`). Two schedulers mean two clocks, and `advanceUntilIdle()` drives only one of them.
- **ViewModel tests use the `MainDispatcherRule`** (`setMain` in `starting`, `resetMain` in `finished`). Default to `StandardTestDispatcher`; use `UnconfinedTestDispatcher` only for flow collectors and simple state checks.
- `MainDispatcherRule` still defaults to `UnconfinedTestDispatcher` until #282; pass a `StandardTestDispatcher` in new tests.

### 3. Flows
- Assert on `StateFlow.value` for the settled state; StateFlow conflates, so intermediate values depend on timing.
- A flow built with `stateIn(WhileSubscribed…)` needs a collector, or `.value` never moves. Collect with Turbine's `flow.test { awaitItem() }`, or with `backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { flow.collect {} }`. Never use a plain `launch` in the test scope, because `runTest` waits for it forever.
- One-time events (`Channel.receiveAsFlow()`): start `events.test { }` before triggering the action, then `awaitItem()` or `expectNoEvents()`.

### 4. Compose UI tests
- **Use the v2 rules:** `androidx.compose.ui.test.junit4.v2.createComposeRule` / `createAndroidComposeRule`, or `androidx.compose.ui.test.v2.runComposeUiTest`. The v1 rules are deprecated. They run effects on an `UnconfinedTestDispatcher`, so a background emission can recompose on the wrong thread (`CalledFromWrongThreadException`, #279).
- Under v2, launched work is queued until the clock advances. If an assertion still sees Loading, call `waitForIdle()` / `runOnIdle {}` first.
- Don't combine the compose rule with a separate `runTest`: that's two clocks. Use `runComposeUiTest {}`, or pass `mainClock.scheduler` to `runTest`.
- **Every explicit wait has a timeout:** `waitUntil(timeoutMillis = …)` or `waitUntilAtLeastOneExists` / `waitUntilDoesNotExist`. Never write "retry until it succeeds" without a limit.
- A screen with a never-ending loop (a custom `withFrameNanos` / `LaunchedEffect` loop) never goes idle. Set `mainClock.autoAdvance = false` and advance a fixed amount.
- Find nodes by text, content description or test tag; assert through the rule, never on raw state right after changing it.

### 5. Use fakes in screen and ViewModel tests; save Room for data tests
- **Screen and ViewModel tests use fake repositories** (hand-written fakes over a `MutableStateFlow`, with switches for failures). Don't use mocks or a real database. Fakes are fast, deterministic and survive refactors.
- **Real in-memory Room is for DAO, repository, migration and kitchen-state tests.** Close the database in `@After`. Bind it to the test dispatcher with `setQueryCoroutineContext(testDispatcher)` (Room 2.7+) so Flow emissions run on the test scheduler, not on Room's own threads.

### 6. Keep few whole-app tests
- Follow the test pyramid: many small tests, a few large ones. Test a screen on its own with fakes.
- Whole-app navigation tests (`SousNavHostTest`, `DigestNavigationTest`) cover a handful of critical journeys only. Add a new one only for a path that can't be covered lower down. Prefer hosting just the relevant nav graph with a `TestNavHostController`.

### 7. Everything has a timeout
- Per test: Robolectric's `org.robolectric.junit.rules.TimeoutRule`. **Not JUnit's `Timeout` rule, which spawns a thread that Robolectric doesn't support.**
- `runTest` has its own timeout (60 s by default; set `kotlinx.coroutines.test.default_timeout` lower for the whole suite).
- The Gradle `Test` task has a `timeout` backstop, and every CI job has `timeout-minutes`, so a hang fails in minutes and names the test (#281).

## Conventions
- Name: `thingUnderTest_triggerOfTest_resultOfTest`, or a backtick sentence (`` `a missing line is substituted` ``). Be consistent within a file.
- Arrange, act, assert. Cover the success path, the error path and boundaries (empty, first and last, exact thresholds).
- Tests live next to the code they cover, mirroring the package.

## Running locally
- Run the tests for the code you changed: `./gradlew :app:testDebugUnitTest --tests '*RecipeDetail*'`, plus `assembleDebug` and `lintDebug`. CI runs the full suite. Wrap every `./gradlew` in `flock /tmp/sous-gradle.lock`.

## Sources
- Coroutines testing: https://developer.android.com/kotlin/coroutines/test
- Flow testing: https://developer.android.com/kotlin/flow/test
- Compose testing, synchronisation and the v2 migration: https://developer.android.com/develop/ui/compose/testing/synchronization, https://developer.android.com/develop/ui/compose/testing/migrate-v2
- Test doubles and strategy: https://developer.android.com/training/testing/fundamentals/test-doubles, https://developer.android.com/training/testing/fundamentals/strategies
- Room testing: https://developer.android.com/training/data-storage/room/testing-db
- Robolectric paused looper and TimeoutRule: https://robolectric.org/blog/2019/06/04/paused-looper, https://robolectric.org/javadoc/4.14/org/robolectric/junit/rules/TimeoutRule.html
- runTest timeouts: https://kotlinlang.org/api/kotlinx.coroutines/kotlinx-coroutines-test/kotlinx.coroutines.test/run-test.html

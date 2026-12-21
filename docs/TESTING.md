# Testing Sous

How tests in this repo are written. The aim is fast, deterministic tests that fail with a clear message instead of hanging. Most app tests run on the JVM under Robolectric, where **the test thread is the main thread**. Most of the rules below follow from that.

New and changed tests must follow this guide.

## The rules

### 1. Never block the main thread
- **No `runBlocking` in tests that touch the UI, a ViewModel or anything that posts to the main looper.** Under Robolectric, a `runBlocking` that waits for main-thread work deadlocks: the work can't run while the main thread is blocked. Use `runTest`.
- **No `Thread.sleep`, `CountDownLatch`, `Future.get()` or `withTimeout` waiting on real time.** Advance virtual time instead (`advanceUntilIdle()`, `advanceTimeBy()`, `runCurrent()`), or wait through the Compose rule (rule 4).
- `runBlocking` is fine in pure engine tests that never touch Android or the main looper.

### 2. Control the dispatchers
- **Production code never hard-codes `Dispatchers.IO` or `Dispatchers.Default`.** Inject a `CoroutineDispatcher` (or scope) so tests can pass a `TestDispatcher`. Code that switches to a real dispatcher runs on threads the test can't control, and that's where timing bugs come from.
- **Use one `TestCoroutineScheduler` per test.** Create test dispatchers from `testScheduler` (or after `Dispatchers.setMain`). Two schedulers mean two clocks, and `advanceUntilIdle()` drives only one of them.
- **ViewModel tests use the `MainDispatcherRule`** (`setMain` in `starting`, `resetMain` in `finished`). Default to `StandardTestDispatcher`; use `UnconfinedTestDispatcher` only for flow collectors and simple state checks.
- `MainDispatcherRule()` defaults to `StandardTestDispatcher`.

### 3. Flows
- Assert on `StateFlow.value` for the settled state; StateFlow conflates, so intermediate values depend on timing.
- A flow built with `stateIn(WhileSubscribed…)` needs a collector, or `.value` never moves. Collect with Turbine's `flow.test { awaitItem() }`, or with `backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { flow.collect {} }`. Never use a plain `launch` in the test scope, because `runTest` waits for it forever.
- One-time events (`Channel.receiveAsFlow()`): start `events.test { }` before triggering the action, then `awaitItem()` or `expectNoEvents()`.

### 4. Compose UI tests
- **Use the v2 rules:** `androidx.compose.ui.test.junit4.v2.createComposeRule` / `createAndroidComposeRule`, or `androidx.compose.ui.test.v2.runComposeUiTest`. The v1 rules are deprecated. They run effects on an `UnconfinedTestDispatcher`, so a background emission can recompose on the wrong thread (`CalledFromWrongThreadException`, #279).
- **Moving a class to v2 is usually just the import.** `setContent`, every finder and assertion, every `perform…` and `mainClock.advanceTimeBy` already wait for the UI to go idle, so they need no `waitForIdle()` around them.
- **`waitForIdle()` is for reading test-side state.** After a bare snapshot-state write in the test (`action = …`), with no rule call since, call `waitForIdle()` (or read inside `runOnIdle {}`) before asserting on a callback list or counter the screen updates.
- **`waitForIdle()` doesn't move virtual time.** It runs work that is due now; a `delay()` in launched work (a debounce, a snackbar timeout) stays pending. Move the clock with `mainClock.advanceTimeBy(ms)`.
- **A screen test with a ViewModel on a test dispatcher shares one scheduler with the rule.** The v2 rule makes its own `StandardTestDispatcher` when the rule is constructed. That is before `MainDispatcherRule` calls `setMain`, so the rule doesn't pick up a `TestDispatcher` installed as Main: it gets a second clock, and the ViewModel's work never runs. Pass the Main dispatcher in:
  ```kotlin
  @get:Rule(order = 0) val main = MainDispatcherRule(StandardTestDispatcher())
  @get:Rule(order = 1) val composeRule = createComposeRule(effectContext = main.dispatcher)

  // composeRule.mainClock.scheduler === main.dispatcher.scheduler
  // A viewModelScope delay(500) runs on composeRule.mainClock.advanceTimeBy(500).
  ```
  Give `MainDispatcherRule` `order = 0` so Main is set first and reset after the compose rule tears down. Pass `StandardTestDispatcher()` (rule 2), so ViewModel work is queued on the shared clock like the composition's.
- **A ViewModel without `MainDispatcherRule` runs on Robolectric's real main looper**, which the compose clock doesn't drive. Its delays need the looper moved: `shadowOf(Looper.getMainLooper()).idleFor(…)`, then `waitForIdle()` (see `NewIngredientRoundTripTest`). Prefer the shared-scheduler setup above in new tests.
- Don't combine the compose rule with a separate `runTest`: that's two clocks. Use `runComposeUiTest {}`, or pass `mainClock.scheduler` to `runTest`.
- **Every explicit wait has a timeout:** `waitUntil(timeoutMillis = …)` or `waitUntilAtLeastOneExists` / `waitUntilDoesNotExist`. Never write "retry until it succeeds" without a limit.
- A screen with a never-ending loop (a custom `withFrameNanos` / `LaunchedEffect` loop) never goes idle. Set `mainClock.autoAdvance = false` and advance a fixed amount.
- Find nodes by text, content description or test tag; assert through the rule, never on raw state right after changing it.

### 5. Use fakes in screen and ViewModel tests; save Room for data tests
- **Screen and ViewModel tests use fake repositories** (hand-written fakes over a `MutableStateFlow`, with switches for failures). Don't use mocks or a real database. Fakes are fast, deterministic and survive refactors.
- **Real in-memory Room is for DAO, repository, migration and kitchen-state tests.** Close the database in `@After`.
- **Run Room on the test's clock.** Build the database with `inMemoryDatabase(dispatcher)`, which calls `setQueryCoroutineContext`, so queries and Flow re-emissions run on the test scheduler, not on Room's own threads. `KitchenFixture(testDispatcher = dispatcher)` and `InventoryFixture(now, dispatcher)` do the same for their database, and the kitchen fixture also runs its repository scope and computation on it. Both fixtures require one.
  ```kotlin
  private val dispatcher = StandardTestDispatcher()
  private val f = KitchenFixture(testDispatcher = dispatcher)

  @Before fun setUp() = runTest(dispatcher) { f.seed() }
  @After fun tearDown() = f.close()

  @Test fun `a write recomputes`() = runTest(dispatcher) {
      f.batch(f.inventory.salsa, 200.0, useBy = f.today)
      f.awaitState { it.snapshot.batchesOf(f.inventory.salsa).isNotEmpty() }
  }
  ```
- **Every `@Before` and test body runs in `runTest` on that same dispatcher.** A `runBlocking`, or a `runTest` with its own scheduler, hangs: Room's queries wait on a scheduler nothing is driving. Reusing the one dispatcher in `@Before` and in the test is fine.
- **Wait by suspending:** Turbine's `flow.test { awaitItem() }`, `flow.first { predicate }`, or `delay(n)` to let virtual time pass (for "nothing recomputes" checks; it runs everything due by then). No `withTimeout` and no polling loops; `runTest`'s timeout is the backstop.
- **`advanceUntilIdle()` doesn't run `backgroundScope` work**, and that includes the Room queries a `backgroundScope` collector starts. A `backgroundScope.launch { dao.observeX().collect { … } }` followed by `advanceUntilIdle()` sees no first item, and later emissions lag one write behind. After a `backgroundScope` collector, wait by suspending (above) or call `runCurrent()`. `advanceUntilIdle()` is fine for work started outside `backgroundScope`: a collector `launch`ed in the test (cancel it before the end) or the fixture's repository scope.

### 6. Keep few whole-app tests
- Follow the test pyramid: many small tests, a few large ones. Test a screen on its own with fakes.
- Whole-app navigation tests (`SousNavHostTest`, `DigestNavigationTest`) cover a handful of critical journeys only. Add a new one only for a path that can't be covered lower down. Prefer hosting just the relevant nav graph with a `TestNavHostController`.

### 7. Everything has a timeout
- Per test, 60 s. In the app, through the test's runner; `TestRunnerGuardTest` fails on a test class without one of these:
  - Robolectric tests: `@RunWith(SousTestRunner::class)`, which applies Robolectric's `org.robolectric.junit.rules.TimeoutRule`. **Not JUnit's `Timeout` rule, which spawns a thread that Robolectric doesn't support.**
  - Every other test: `@RunWith(SousJUnitRunner::class)`, which applies JUnit's `Timeout` (fine off Robolectric). It also fails a busy loop, which Robolectric's rule can't interrupt.
  - Engine tests (JUnit 5): no annotation. `engine/src/test/resources/junit-platform.properties` sets Jupiter's default timeout to 60 s in `SEPARATE_THREAD` mode, so a busy loop fails too, not just a blocked wait (#321). kotest is only used for assertions and property checks there, with no kotest specs, so the Jupiter timeout covers `checkAll` as well. Override one test with `@Timeout` if it ever needs to.
- `runTest` has its own timeout: 60 s by default, set to 30 s for the app's tests (`kotlinx.coroutines.test.default_timeout` in `app/build.gradle.kts`).
- The app's Gradle `Test` task has a 20-minute `timeout` backstop, and every CI job (the engine job included) has `timeout-minutes`, so a hang fails in minutes and names the test (#281).
- **Test durations are wall-clock; the timeouts aren't.** Reports and the slowest-tests list count time the machine was asleep, but `runTest`'s timeout and the Gradle timeout don't count it, so a laptop suspended mid-run shows a test that "took" hours yet failed at its normal limit (#292). Before treating a huge duration as a hang, check for a suspend: `journalctl --since <start> | grep -i suspend`.

## Conventions
- Name: `thingUnderTest_triggerOfTest_resultOfTest`, or a backtick sentence (`` `a missing line is substituted` ``). Be consistent within a file.
- Arrange, act, assert. Cover the success path, the error path and boundaries (empty, first and last, exact thresholds).
- Tests live next to the code they cover, mirroring the package.

## Running locally
- Run the tests for the code you changed: `./gradlew :app:testDebugUnitTest --tests '*RecipeDetail*'` (or `:engine:test --tests …`), plus `assembleDebug` and `lintDebug`. CI runs the full suite. The other checks (engine coverage, seed tools, release scripts) are listed in [DEVELOPMENT.md](DEVELOPMENT.md#tests-and-checks). Wrap every `./gradlew` in `flock /tmp/sous-gradle.lock`.

## Sources
- Coroutines testing: https://developer.android.com/kotlin/coroutines/test
- Flow testing: https://developer.android.com/kotlin/flow/test
- Compose testing, synchronisation and the v2 migration: https://developer.android.com/develop/ui/compose/testing/synchronization, https://developer.android.com/develop/ui/compose/testing/migrate-v2
- Test doubles and strategy: https://developer.android.com/training/testing/fundamentals/test-doubles, https://developer.android.com/training/testing/fundamentals/strategies
- Room testing: https://developer.android.com/training/data-storage/room/testing-db
- Robolectric paused looper and TimeoutRule: https://robolectric.org/blog/2019/06/04/paused-looper, https://robolectric.org/javadoc/4.14/org/robolectric/junit/rules/TimeoutRule.html
- runTest timeouts: https://kotlinlang.org/api/kotlinx.coroutines/kotlinx-coroutines-test/kotlinx.coroutines.test/run-test.html

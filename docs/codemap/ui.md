# UI

The screen pattern and the shared UI helpers. Index: `OVERVIEW.md`. The look (colors, type,
charts) is `docs/design/ui-redesign.md`. Follow `feature/receipts`, `feature/scan`,
`feature/products`, `feature/home`.

## Pattern

- ViewModel: `@HiltViewModel class XViewModel @Inject constructor(repo…)`,
  `val state: StateFlow<XUiState>` (immutable data class, or sealed Loading/Loaded/Missing),
  `fun onEvent(event: XEvent)` with a `sealed interface XEvent`, one-shot effects through
  `Channel<XEffect>(BUFFERED)` exposed as `val effects = _effects.receiveAsFlow()`.
  `stateIn(viewModelScope, WhileSubscribed(5_000), initial)`. Every ViewModel has a test
  (`testing.md`).
- Screen file: `fun XRoute(onBack…, viewModel: XViewModel = hiltViewModel())` collects with
  `collectAsStateWithLifecycle()` and effects in a `LaunchedEffect`, then calls a stateless
  `fun XScreen(state, onEvent, …)`. Sub-parts are `private`/`internal` composables (big screens
  split into `XSections.kt`). Components have a `@Preview`.
- Navigation: `@Serializable` destinations in `app/ui/Destinations.kt` (ids only, **never a
  receipt URL**), wired in `MainNavHost` in `app/ui/EksodaApp.kt`. Top-level tabs are in
  `app/ui/MainTabs.kt` (`EksodaNavigationBar` under 600 dp, `EksodaNavigationRail` wider, Scan
  as the raised button). A new feature goes in `app/build.gradle.kts` dependencies. Back on a
  tab other than Home returns to the previous tab; only Back on Home leaves the app.
- Shared elements between screens: `Modifier.sharedBoundsIfAvailable(SharedKeys…)` (`core:ui`
  `motion/`).
- **Compose stability:** `config/compose/stability.conf` marks every `core:model` type stable.
  Keep `core:model` immutable (no `var`, no mutable collections). List rows are plain `Row`s,
  not `ListItem` (see `ReceiptRow`). Lazy rows use `Modifier.animateItem()`.
- Text fields keep their text in the screen (`rememberSaveable`) and send changes to the
  ViewModel; never feed a `TextField` from a Flow.
- Screens without a `Scaffold` (Home, Insights) set `LocalContentColor` to `colors.ink`, or
  plain `Text` draws black.
- The splash screen stays up while `AppState` is `LOADING` (`MainActivity`).

## Look and layout

- Colors from `MaterialTheme.colorScheme` or `EksodaTheme.colors`, never a hex in a screen.
  Cards are `SectionCard`, small labels `OverlineText`, figures `StatRow`.
- **Tab header:** core:designsystem `TabHeader` on every top-level tab (Home and Insights at the
  top of their scroll; Receipts and Products in the `Scaffold`'s `topBar` with
  `windowInsetsPadding(TopAppBarDefaults.windowInsets)`). One action is a `HeaderTileButton`,
  several are `TooltipIconButton`s. Every icon-only action has a tooltip with its label
  (`TooltipIconButton`, or `LabelTooltip`).
- Scan is the only primary action: no FAB on a tab. Empty states: a title without a final
  period, and the action that fills the screen wherever the user can act.
- Insights cards fold to their title (`FoldableCard`, `SectionCard`'s `expanded`); the folded
  set is kept in `SettingsRepository.foldedInsightsCards`.

## Strings and formatting

- Every string in `values/`, `values-el/` and `values-en/` of its module (lint fails
  otherwise). Plurals for counts. Never capitals (CLAUDE.md). The app's language:
  `core:ui` `AppLanguage`.
- Error codes → `importErrorRes(code)`; money → `MoneyText` / `formatMoney(money, appLocale())`;
  category names → `categoryNameRes(slug)`. Receipt text is shown as printed, never translated.
- Changes in words: below double a percentage (`formatPercent`, never grouping thousands); from
  double up a multiple (`formatMultiple`, "27 times as much").
- `core:ui` helpers: `dateFormatter(pattern, locale)` (cached; never `DateTimeFormatter.ofPattern`
  in a composable), `dayTimeLabel`, `searchKey` (accent-free matching of in-memory lists),
  `DelayedProgressIndicator`, `EmptyState`, `AmountDialog` (`parseMoneyInput`), `IncomeDialog`,
  `DateRangeDialog`.

## Periods

- `core:model` `PeriodPreset` (Today, This week from Monday, This month, Last month, 3 months,
  This year): `soFar(today)` for Insights, `range(today)` for the receipt filter.
- A `Period` carries a `PeriodStep`; comparisons use core:engine `Period.comparison(step)` (the
  same days a step back, or the equal-length days just before). The engine's `PeriodStep` mirrors
  the model's (`PeriodStepTest`). Home's pace compares the same day of last month
  (`totalBySameDay`).
- A category row in Insights opens `CategoryDetailDestination(categoryId, from, to, step)`
  (feature:insights `category/`, `AnalyticsRepository.getCategoryDetail`); its total equals the
  row's. A null `categoryId` is "Uncategorized".
- Home opens Insights on "This month" (`showThisMonth`, `showCategories`; `MainTabs` keeps the
  flags, Insights clears them).

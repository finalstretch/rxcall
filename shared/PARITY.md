# Parity

iOS is primary. Android follows. This file is the ledger of where Android
stands, so a gap is visible rather than discovered by a user.

**The rule.** A change under `ios/Rxcall/Rxcall/Core/` lands with the Android
equivalent in the same PR, or adds a row here saying Android is behind and
why. Never silently.

**Core must be at parity. UI must not be.** A Compose app that imitates
SwiftUI is wrong on Android — it should use Material 3, the system back
gesture and the system share sheet. The fixtures pin behaviour; they say
nothing about pixels, deliberately.

## Core

| iOS | Android | Pinned by | Status |
|---|---|---|---|
| `Core/Models.swift` | `core/Models.kt` | `fixtures/matching/` | **done** |
| `Core/OpenFDAClient.swift` | `core/OpenFDAClient.kt` + `core/RecallMatcher.kt` | `fixtures/matching/` | **done** — matcher pinned by fixtures; the fetch is not, it only has to fetch |
| `Core/DrugIndex.swift` | `core/DrugIndex.kt` | `fixtures/scanning/` (indirectly) | **done** |
| `Core/ScanAccumulator.swift` | `core/ScanAccumulator.kt` | `fixtures/scanning/` | **done** — 2 fixtures, vote counts and all |
| `Core/RecallGlossary.swift` | `core/RecallGlossary.kt` | `fixtures/glossary/` | **done** — 3 tests green |
| `Core/MedlinePlus.swift` | — | — | not started |
| `Core/RecallStore.swift` | `core/RecallStore.kt` | — | **done** — list, check state and cache |
| `Core/BackgroundRefresh.swift` | — | — | not started — WorkManager, not a port |
| `Core/NotificationRouter.swift` | — | — | not started |

## Known divergences

**The glossary table lives in two places.** `RecallGlossary.swift` holds it
inline and is the source of truth; `shared/data/glossary.json` is *exported
from it* by `tools/record_fixtures.sh`, and Android reads the JSON. Two copies
is not the end state — iOS should read the JSON too — but that means editing a
shipped, approved app, so it waits for its own PR and its own review.
`fixtures/glossary/` catches any drift between them in the meantime.

**Sorting ties resolve by input order, and only Kotlin promises that.**
`RecallMatcher`, `DrugIndex.suggestions` and `ScanAccumulator.candidates` all
sort on a few keys and leave full ties alone; the tied items keep the order
they came in. Kotlin's `sortedWith` is a stable sort and
guarantees this. Swift's `sorted(by:)` does not — it is an introsort, and only
happens to be stable at the list sizes one medication produces, because small
ranges fall to insertion sort. `fixtures/matching/plain-name-sorts-newest-first`
pins the current behaviour (three fully-tied 2023 recalls in input order), so
if a future Swift release changes the threshold the fixture will catch it. Not
worth working around today; worth knowing it is luck and not contract on the
iOS side.

**One `DrugIndex` rule is ported but not pinned.** `matches(inText:)` ignores
any generic name shorter than six characters, because the index carries
malformed records whose whole name is an ordinary word — `cough`, `bloom`,
`ollm` — and they would match a cough syrup label. Neither scanning fixture
contains such a word, so deleting the rule from the Kotlin leaves the fixtures
green. Checked, by deleting it. There's a Kotlin-side unit test holding it in
the meantime, marked as such, but a recorded fixture would be better and would
pin iOS too.

Worth knowing what the rule costs: `zinc`, `urea`, `senna` and `mesna` are real
generics suppressed by the same length check. That is iOS's tradeoff and
Android matches it rather than quietly improving on it.

**Android stores the medication list in a JSON file, not Room yet.**
`data/MedicationStore.kt` writes the list to the app's private storage. Room is
still the intended destination and the mapping table says so, but the shape of
what's stored is still moving — the scanning fields and whatever notifications
need aren't settled — and a schema with migrations is worth having only once it
stops changing. The store is one file behind a two-method interface, so swapping
it is contained. Nothing about the privacy promise changes either way: the file
never leaves the phone.

**Background checks are not a port.** `BGAppRefreshTask` has no Android
equivalent worth imitating. WorkManager gives real scheduling guarantees where
iOS gives none, so Android's checks will be more reliable, not merely
equivalent. The behaviour that must match is *what counts as a new recall* —
that lives in `RecallMatcher` and is pinned by fixtures.

## Bugs the fixtures pin — do not reproduce these on Android

Expected values are recorded from the shipped iOS code, so a bug in iOS becomes
a bug written into the contract. When one is found it gets recorded here rather
than quietly fixed in the fixture, because the fixture's job is to describe what
iOS does. Android implements the **correct** behaviour and the fixture is
re-recorded once iOS is fixed.

None open right now.

### ~~`openfda.product_ndc` is never read~~ — found 2026-11-22, fixed 2026-12-20

`Recall.OpenFDA` declared `brandName`, `genericName` and `productNdc` in
camelCase with no `CodingKeys`, and `OpenFDAClient` uses a plain `JSONDecoder`
with no key strategy. openFDA sends `brand_name`, `generic_name` and
`product_ndc`, so every one of those decoded as `nil`. `openfda` itself was
present, which is why nothing ever looked wrong.

The effect was on `Recall.allNDCs`, which unions the structured field with NDCs
parsed out of `product_description`. Only the text path worked. So an NDC the
person entered matched **only when the recall spelled it out in its
description**, and was silently missed when it lived in the structured field —
the reliable one.

Fixed by adding `CodingKeys` to `OpenFDA`. Exactly one recorded value moved:

| Fixture | NDC lives in | Was | Now |
|---|---|---|---|
| `matching/ndc-written-into-the-description` | `product_description` | `ndc` | `ndc` — unchanged |
| `matching/ndc-beats-everything` | `openfda.product_ndc` | `name` | `ndc` |

Every other fixture re-recorded byte-identical, which is the evidence that the
change was contained: the glossary, both scanning fixtures and the other three
matching fixtures were untouched.

Seen end to end on both platforms with the live 2026 Xanax XR recall
(`D-0444-2026`), whose NDC `58151-505` appears only in the structured field:
"4 possible matches — check lot numbers" became "Recall matches your bottle",
and Android produced the same ordering and the same grades.

## Open question — “Lack of Assurance of Sterility”

Not a bug, but worth a decision, and the glossary port is what surfaced it.

The table is first-hit-wins, and the entry keyed on `lack of assurance` sits
above the one keyed on `sterility`. So `Lack of Assurance of Sterility` gets:

> The manufacturer couldn't show that its process was properly controlled.
> Often a paperwork or process issue rather than a known problem with the
> product.

rather than:

> The product may be contaminated with bacteria, mold, or another
> microorganism.

**242 of 1,000 ongoing recalls sampled on 2026-11-22 carry that exact phrase** —
roughly a quarter of everything the app will ever show — and every one of them
is Class II.

There's a real argument for the current wording: *lack of assurance* of
sterility means the manufacturer can't demonstrate sterility, not that
contamination was found, so describing it as a process failure is accurate.
The part that gives pause is the tail — “often a paperwork issue rather than a
known problem with the product” — attached to a quarter of all recalls, some
of which follow media fills that did grow bacteria.

Options, for whoever picks this up: leave it, reorder so `sterility` wins, or
give the phrase its own entry that says the manufacturer couldn't demonstrate
sterility without implying paperwork. It changes wording in a shipped app, so
it wants its own PR either way, and the glossary fixture would have to be
re-recorded with it.

## Platform mapping

| iOS | Android |
|---|---|
| SwiftUI | Jetpack Compose |
| SwiftData | a JSON file for now, Room later — see below |
| `@AppStorage` | DataStore |
| VisionKit `DataScannerViewController` | CameraX + ML Kit Text Recognition |
| GS1 barcode payloads | ML Kit Barcode Scanning (AIs still parsed by us) |
| `BGAppRefreshTask` | WorkManager |
| `UNUserNotificationCenter` | `NotificationManager` + `POST_NOTIFICATIONS` |
| VoiceOver / Dynamic Type | TalkBack / `sp` units and font scale |

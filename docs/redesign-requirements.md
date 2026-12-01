# FRP Jump redesign requirements

The numbered redesign rules live in the root [AGENTS.md](../AGENTS.md#redesign-requirements). This page holds their full wording, which binds the same way as the summaries there. The rules record approved direction, not evidence that a slice is implemented or verified. Settle unapproved interaction, layout and implementation details through each slice's contract and review; gallery suggestions alone do not approve additional changes.

## Rule details

**Rule 1.** Redesign Devices, Tunnels, Sessions, Settings, assistant entry and context, and gestures on those lists. Devices selects a device, Tunnels manages access, and Sessions returns to started work.

**Rule 2.** Keep Terminal, Files, Web and MQTT as they are except for separately approved narrow routing changes; check opening and return when a route changes. A possible hidden-files empty-state fix is a proposal, not approval to change Files.

**Rule 3.** State and operations remain owned by existing layers, under the [operations surface contract](contracts/surfaces/operations.md). UI and LLM tools consume shared operations and state where already provided; UI owns presentation, selection, navigation and feedback. The assistant receives only already permitted tools and data; references do not grant authority or introduce credentials, data access or capabilities.

**Rule 4.** Each decision or rule has one authoritative owner. Extract shared logic with the same semantics into reusable functions or modules at that owning layer, and have callers consume them rather than duplicate it across layers. Keep UI- and LLM-specific concerns out of shared logic. Moving a control or adding bulk actions must not create another execution path. Provider capabilities and operations supply one shared screen and shared components.

**Rule 5.** Favor fast delivery and readable, compact code following existing architecture and APIs. Handle realistic failures and preserve contract and security invariants; avoid speculative fallbacks, abstractions and defenses for impossible or unsupported cases. This does not reduce required checks or widen scope.

**Rule 6.** Use the fewest elements and understandable steps that achieve the task. Give each task one clear home, show each detail once, and avoid duplicate controls unless an approved shortcut adds value and uses the same action and form. Put the object name first and distinguishing details second. Let labels reflow when space is tight.

**Rule 7.** Keep frequent actions in context and rare actions in menus. Show scope before bulk actions; retain the existing top Undo notice and required warnings for irreversible actions. Show applied filters. Clearing a query or resetting a filter must preserve independent criteria.

**Rule 8.** Reuse FRP Jump's Roboto, palette, glyphs, shapes, notices and forms; equivalent actions look and behave alike. Before drafting a mock for an existing interaction, inspect the production component, its localized strings and a rendered reference. Match the component's layout, labels, action order, emphasis and applicable states in the mock. Implement through the same production component, extending its data where necessary. In review, compare the mock and the implementation with the existing reference at comparable sizes and state. Before designing each UX change, study how popular apps handle the same task and consult relevant platform guidance. Adapt those patterns to FRP Jump's controls and normal mobile sizing. In review, identify the relevant references and the behavior adapted. Match equivalent header controls to the mock in corner radius, height, alignment and interaction states. Use the [shared main tab header frame and control metrics](design/tokens.md#main-tab-header) for Devices, Tunnels and Sessions. Follow platform accessibility guidance for touch targets independently of visible control size. Show compact segmented pairs as one group, with a separate, non-overlapping touch target of at least 48 × 48 dp for each action. Preserve approved R39 Settings order, appearance, controls and values.

**Rule 9.** Make state suggest the next step: provide useful empty, loading and error states, retain input on save failure, distinguish status without color, and preserve accessibility, progress and safety feedback. Distinguish an empty collection from a search with no matches. Offer the recovery appropriate to the cause, and expose each interactive control’s name, role and state to accessibility services.

**Rule 10.** General Settings opens from the same gear on Devices, Tunnels, and Sessions. Contextual paths such as the update announcement remain available. Back returns to the invoking tab and retains its profile, search, filters and list position where applicable. See [Settings entry](design/tokens.md#settings-entry).

**Rule 11.** Settings and bottom navigation open the same assistant chat. When off, hide bottom and contextual entries; Settings can open that chat with an explanation, disabled composer and a route back to assistant settings. Preserve history, drafts and lifecycle under the existing privacy guarantees.

**Rule 12.** Tunnels has one list across profiles. Device navigation selects the profile and device; preserve search, active filtering, favorites, permission marks and Undo. The device filter opens as a bottom sheet with search and checkbox multiselect; show the selection count and provide single-tap reset. Keep each device group name visible when filtered; hide empty groups in the general list and give a selected empty device one add action. Tapping a picker row toggles it once. Preserve selection through search and scrolling and keep the last result reachable with the keyboard open. At rest, show search, the compact square device picker, active toggle/count and power action in one row. The count and power action use the same device and search scope; the count also includes observed WB SSH activity, while power applies only to managed FRP tunnels. While search has focus, give it the toolbar and provide one-tap return to the ordinary controls. Preserve the query and selected devices on return. Allow reflow at large font.

**Rule 13.** Reuse the tunnel form with SSH and port 22 as the approved default. Active SSH's folder opens existing Files; the off-state menu retains its Files entry.

**Rule 14.** Devices supports online filtering, search and favorites without duplicate entries; label and icon editing reuse the existing form. Retain the profile-name treatment. Tunnel management belongs on Tunnels.

**Rule 15.** Sessions supports search, opening a session, closing one or selected sessions with existing Undo, and assistant sessions. Closing a session leaves its tunnel on. A tunnel's Terminal action creates a session at zero, opens the one at one, and offers a choice at several.

**Rule 16.** On Devices and Tunnels, a right swipe reveals favorite without executing it. On Devices, Tunnels and Sessions, a left swipe reveals Ask Assistant without executing it; long press starts multi-selection. Preserve vertical scrolling and system Back.

**Rule 17.** Context entries use the shared chat and attach one or more identifiable objects to the next message. Provide a stable context slot, show and allow removal of context, and keep the question field as a question rather than prefilling an object title; never send automatically or change permissions. History reflects what was sent, and the context clears from the next message.

**Rule 18.** Multi-selection actions affect exactly the selected active tunnels or selected sessions, with one Undo. Select all targets the current list.

**Rule 19.** Root orchestrates scope, acceptance and closure; Terra implements and Sol independently reviews every slice, including UI slices. One coherent slice is one PR. Before implementation, inspect the worktree and agree and record any required feature contract. Review each slice top-down across every affected layer and entry point, not only the diff, for fragmented or overengineered logic and the architecture boundary; review the diff and Gitleaks results before pushing.

**Rule 20.** Run focused logic and changed-screen tests and required repository gates, covering complete changed paths, immediate transitions, visible outcomes and steps. The independent reviewer must compare implementation screenshots of each changed screen and its distinct changed states side by side with the corresponding approved mock at matching viewport and data. Exercise affected transitions, such as search focus and return, filter reset, selection across scrolling, bulk scope and Undo. Verify the resulting objects and state. Block merge on a failed acceptance criterion until the fix passes review. Check portrait, narrow screens and long names; check landscape, large font and keyboard when relevant. Broaden checks for shared navigation, security, stored data or authority. After merge, verify the matched commit on main, repeat relevant checks and inspect changed-screen screenshots; release the slice and verify the downloaded APK and checksum under repository release authorization rules. Start the next slice after the previous release is confirmed. Report actual evidence and limits, never unrun checks or releases as complete.

For shared provider behavior, exercise the same scenario through each provider's
normal entry point with equivalent data and state. Check the visible result and
resulting state through taps, menus, gestures, selection, filters and Back where
applicable. Review declared provider capabilities independently of app actions
such as favorites and assistant context. Report the interactions exercised for
each provider and any gap in coverage.

## Reference examples

[Gmail search and filters on Android](https://support.google.com/mail/answer/6593?co=GENIE.Platform%3DAndroid&hl=en) and [Files by Google selection](https://support.google.com/files/answer/9808835?hl=en) illustrate separate query and filter criteria and selecting multiple items before acting. Android documents [collapsed and expanded search](https://developer.android.com/develop/ui/compose/components/search-bar) and [accessible touch targets and labels](https://developer.android.com/guide/topics/ui/accessibility/apps).

# Designing for the comeback

Crack has one loop. Someone starts a joke, someone else adds a Dish, and either can reply until the creator ends the conversation. The most important design question is **can a reader see the setup, understand who said what and jump in at the right line?**

## Comic Strip Home

These are shared Compose renders with fictional accounts in a 390 × 844 dp viewport. The baseline comes from `dd00f35`. The updated Home includes more examples to show how much fits before scrolling.

| Screen | Before | Proposed |
| --- | --- | --- |
| Discovery | ![Two setups with participant icons](screens/home-before.png) | ![The setup and a clickable comeback on each card](screens/home.png) |
| Reply | ![A separate page for writing a reply](screens/reply-before.png) | ![A quoted line and reply field beneath the conversation](screens/reply.png) |

| 360 × 720 dp | Reveal one Dish | 135% type at 320 dp |
| --- | --- | --- |
| ![Five complete exchanges](screens/home-360.png) | ![One visible comeback and four Reveal controls](screens/home-reveal.png) | ![Setup and comeback stacked for larger type](screens/home-large-text.png) |

| Reading | Dark mode | Writing |
| --- | --- | --- |
| ![Nested replies with an inline Dish action](screens/thread-phone.png) | ![Thread in dark mode](screens/thread-dark.png) | ![Editable joke card with character limit](screens/new-crack.png) |

## Research and decisions

This is a desk review of product documentation, design guidelines and published research. It identifies patterns worth testing. It does not establish that people prefer the redesign.

### 1. Let the exchange sell the joke

[Discord's reply guide](https://support.discord.com/hc/en-us/articles/360057382374-Replies-FAQ) describes why a referenced message helps in fast conversations. [Slack's threads guide](https://slack.com/help/articles/115000769927-Use-threads-to-organize-discussions) separates a conversation from the messages surrounding it and surfaces unread activity.

Comic Strip pairs the setup with the newest visible direct Dish. The diagonal seam and bolt separate the two voices. At default text size the example set fits five complete exchanges at 360 × 720 and 390 × 772 dp. Long jokes grow to four lines per panel and open in full in the conversation. Above 120% text scale the panels stack.

- Tap a setup to read. Answer it from the thread or tap **Dish first** on an empty, eligible Crack. Tap a visible comeback to respond to its author. Only the send control publishes text.
- Try **Hide Dishes** to think of a comeback first. The covered answer is also removed from the accessibility tree. **Reveal** shows one line. Returning from a conversation preserves its reveal and scroll position. A new batch resets individual reveals. **Show Dishes** uncovers the feed.
- The API supplies the previews in the same response as the setups. A single extra database query selects the newest visible direct Dish per root. The client requests ten open Cracks and one extra to decide whether to offer more.
- Check the target against the freshly loaded thread. If it disappeared or became hidden, open the thread with a message. If the creator ended the Crack, open it for reading.
- Keep **Open**, **Ended** and **All** visible on Home. Re-selecting the current bottom tab returns to the top. Only Shuffle explicitly requests a different sample. A small pool can still repeat jokes.

### 2. Keep the punchline in view

[Nielsen Norman Group's contextual swipe research](https://www.nngroup.com/articles/contextual-swipe/) highlights discovery problems with hidden actions. [W3C's guidance on dragging](https://www.w3.org/WAI/WCAG22/Understanding/dragging-movements.html) calls for a single-pointer alternative. [Android's Compose accessibility guidance](https://developer.android.com/develop/ui/compose/accessibility/api-defaults) recommends 48 dp touch targets.

**Dish back** is a visible button. Dragging a line to the right is an optional shortcut that opens the same editor. A short drag springs back without posting. Replies live under the thread with a named recipient and a short quote. Compact keyboard layouts prioritize the recipient and send action. Nested replies keep a bounded indent and a tappable reference to their parent.

### 3. Let the reader decide when to move

[Android's guidance on list state](https://developer.android.com/develop/ui/compose/state-saving), [Apple's feedback guidance](https://developer.apple.com/design/human-interface-guidelines/feedback), and [Nielsen Norman Group's visibility heuristic](https://www.nngroup.com/articles/visibility-system-status/) shaped the navigation and loading behavior.

- Preserve the list position while reading a thread or visiting an account. Commit a replacement feed only when the request succeeds. A failed shuffle leaves Retry alongside the current jokes.
- Highlight an incoming line if visible. For a new line outside the viewport in an expanded branch, offer a jump to the latest one. Leave collapsed branches closed. This cue is transient, with no persistent unread count.
- Only jump automatically to a requested reply target or the reader's own post. Key navigation by line ID. Use brief press feedback, a die turn on shuffle and a temporary highlight. State changes are also communicated through text, icons and selected states.

[W3C status messages](https://www.w3.org/WAI/WCAG22/Understanding/status-messages.html) and [animation from interactions](https://www.w3.org/WAI/WCAG22/Understanding/animation-from-interactions.html) inform the review checklist. These web guidelines are useful checks for the mobile design. Native accessibility still needs device testing.

### 4. Keep the joke voluntary

McGraw and Warren's [Benign Violations](https://leeds-faculty.colorado.edu/mcgrawp/pdf/mcgraw.warren.inpress.pdf) studies how something can feel both wrong and acceptable in a humorous context. That judgment can differ across people. [Bluesky's reply controls](https://bsky.social/about/blog/08-28-2024-anti-toxicity-features) and [Threads' audience controls](https://about.fb.com/news/2025/03/new-threads-features-more-personalized-experience-you-control/) show ways to give people agency over a public conversation.

Crack keeps its existing rules. A creator can reply to Dishes and end the Crack with confirmation. Other participants can hide or report content. Closed threads stay readable. A hidden line cannot become a discovery teaser. There are no leaderboards, artificial reactions or prompts to target a person.

[Threads' draft workflow](https://about.fb.com/news/2024/08/new-threads-features-for-creators-and-businesses/) illustrates the value of pausing before publishing. Here a single draft lives in memory. Leaving with text asks for confirmation. If the conversation closes during writing, the author can copy the text. App termination can still lose the draft.

## Visual system

Keep the original violet, paper background, illustrated faces and ink outlines. Use saturated cards for the setup, quieter surfaces for replies and an accent for the current action. The curved underline and halftone pattern are drawn in Compose. [Outfit](https://github.com/google/fonts/tree/main/ofl/outfit) at weights 500 and 800 carries the rounded forms of the wordmark into the UI. The [SIL Open Font License](../composeApp/src/commonMain/composeResources/files/Outfit-OFL.txt) ships alongside the font resources.

## What to check with people

Use two accounts on an isolated backend. Alternate the order of the baseline and candidate builds across participants. Ask for outcomes without naming buttons. Record first tap, wrong recipient, completion without help and where someone hesitates. Measure each task separately.

| Prompt | Look for |
| --- | --- |
| “Answer the joke. Now answer James specifically.” | The user can distinguish the two recipients before sending. Count any misdirected replies. |
| “Find a reply you read earlier. I'll post while you read.” | The reader stays on the same line, can locate new activity and gets back to the parent. |
| “Start writing, leave, then change your mind.” | The text survives Keep writing. No message is sent. |
| “Close your joke while I type.” | The reader can retrieve the unsent line and read the ending. Neither account can add another reply. |
| “Find a finished conversation and hide a line.” | Filters, read-only status, moderation and restoration are discoverable without hints. |

Repeat with large type, keyboard raised, reduced motion, dark mode, TalkBack and VoiceOver. Check focus after a modal closes and confirm every gesture has a usable tap path. Treat a wrong recipient, an accidental post or exposed hidden content as a blocker. No usability results or conversion gains are claimed here.

Reproduce the screenshots using the [mobile verification commands](../README.md#verification). The checked-in previews are reduced to one pixel per dp for review.

# Reach metrics

Baseline taken on 2026-12-07, before the community submissions. GitHub keeps traffic for 14 days and the Sonatype
portal for 3 months, so copy the numbers here at least every two weeks.

Sources:

- GitHub: Insights → Traffic (<https://github.com/dbuedenbender/fxpilot/graphs/traffic>), owner only.
- Maven Central: Central Portal → Publishing Settings → Publisher Insights, namespace `io.github.dbuedenbender`
  (enrolled 2026-12-07). The numbers come from Scarf; "companies" are matched by IP address and are an estimate.

## GitHub traffic (last 14 days)

| Taken | Period | Views | Unique visitors | Clones | Unique cloners | Referrers |
|---|---|---|---|---|---|---|
| 2026-12-07 | 2026-11-23 to 2026-12-06 | 171 | 5 | 996 | 269 | github.com (28 views, 1 visitor), dbuedenbender.github.io (1/1) |

Almost all views in the baseline are the owner's own (pull requests, Actions runs). Clones are mostly automated: CI,
Dependabot, Glama's source build and mirrors.

## Maven Central downloads

| Taken | Month | Downloads | Unique sources | Companies |
|---|---|---|---|---|
| 2026-12-07 | 2026-11 | 261 | 67 | 22 |
| 2026-12-07 | 2026-12 (to 12-07) | 162 | 61 | 15 |

CI runs inflate downloads. Unique sources per month is the better signal.

## What to watch

- New referrers on GitHub: jfx-central.com, news.ycombinator.com, reddit.com, foojay.io, glama.ai.
- Unique sources per month on Maven Central.
- Stars, forks and issues from people other than the owner.

## Submissions

| Date | Channel | Link |
|---|---|---|
| 2026-12-07 | JFX Central library page | <https://github.com/dlsc-software-consulting-gmbh/jfxcentral-data/pull/424> |
| 2026-12-07 | Java Annotated Monthly (JetBrains) | Email to JAM@jetbrains.com, for the January 2027 issue |

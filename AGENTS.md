# Working on Xave with agents

## Council rounds

These scope the `council` skill's rounds in this repo. Reviews run out of usage limit here before anything runs out of CPU.

- **Round 1 is exhaustive.** Members review the whole diff and list every blocking finding in that one report, each with the page or input that shows it.
- **Later rounds review the delta**: `git diff <last reviewed SHA>...<new SHA>`, the code that calls it or that it calls, and the findings still open. Put both SHAs in the brief. Review the whole diff again when the delta changes most of the files under review, or when the branch was merged with `main`.
- **Test results travel in the brief.** The author runs both suites on the reviewed SHA and pastes the results. Members run a test only to reproduce a finding.

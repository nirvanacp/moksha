---
name: moksha-babysit-pull-requests
description: Watch the open pull requests of the current task until their automated checks and bot reviews (Greptile) are settled, fixing and answering what they find. Use when the user asks to babysit, watch or monitor pull requests, or to handle bot review findings on them.
---

# Babysit pull requests

To babysit is to watch the open pull requests of the current task until their automated checks and bot reviews are settled, fixing what they find. It covers every pull request of the task, in every repository, and follows the Moksha `AGENTS.md` rules for each fix's repository, commit format and public boundary. A request to babysit authorizes pushing review fixes to those branches; it never authorizes a merge.

1. **Find the reviewers first.** Right after opening the pull requests, check which repositories have automated checks or a review bot, and babysit only those. Use `gh pr checks <n> --repo <repo>`, `gh pr view <n> --repo <repo> --json comments,reviews,statusCheckRollup` and the repository's `.github/workflows` triggers. Greptile shows a `Greptile Review` check and posts a summary comment within a few minutes of the pull request opening. A repository with neither, or whose workflows run only by hand (`workflow_dispatch`), has nothing to wait for. Say so, stop watching that pull request, and do not count it as pending.
2. **Wait only for automated signals.** Wait on checks and bot reviews. Never wait for human reviewers or human comments. A comment the user writes, such as their own review request, is not a task unless it asks for a change.
3. **Read every finding.** Greptile edits one summary comment in place and puts its findings in inline review comments.
   - Read both kinds: the summary with `gh api repos/<repo>/issues/<n>/comments`, the inline comments with `gh api repos/<repo>/pulls/<n>/comments`.
   - The summary's footer says "Last reviewed commit" and "Reviews (N)". A review counts for the current branch only when that commit is the pull request's head SHA.
   - The Confidence Score runs from 5/5 (merge) down to 0/5. Inline findings carry P0 (critical, must fix), P1 (high, should fix) or P2 (medium, consider).
4. **Act on each finding.** Check each finding against the code or document before changing anything.
   - **Valid:** fix it in the owning repository with that layer's checks and records, commit, and push to the pull request's branch.
   - **Wrong:** do not change the code.
   - **Either way:** reply on the inline thread (`gh api -X POST repos/<repo>/pulls/<n>/comments/<id>/replies -f body=...`). Name the fixing commit, or explain why the finding does not apply; Greptile learns from these replies.
   - Do not resolve threads, and do not react with 👍 or 👎 unless the user asks, because those reactions train the bot.
5. **Ask for a re-review after every pushed fix.** Greptile reviews a pull request when it opens and does not review later pushes on its own. After pushing fixes, comment `@greptile-apps review` on the pull request once. This handle starts a re-review in these repositories; Greptile's documentation names it `@greptileai`, so try that one if the first gets no reaction. A 👀 reaction means it is reviewing, 👍 that it finished, and 😕 that it failed, in which case comment again. Do not ask again while a review is running or when the last reviewed commit already equals the head SHA.
6. **Settle and hand back.** A pull request is settled when every check passes and the last reviewed commit equals its head SHA with no unanswered finding.
   - When every pull request is settled, stop watching them all and hand back.
   - In the final response, give each pull request's URL, head SHA, check state and review outcome, and list any repository left without a reviewer.
   - If the tools stay pending for a long time, or a check fails for reasons outside the change, report that instead of waiting.
   - Review comments handled while babysitting are not review documents and need no saved file.

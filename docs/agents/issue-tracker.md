# Issue tracker: GitHub

本仓库的 issue 和 spec 存放在 GitHub Issues，使用 `gh` CLI 操作。

## 常用操作

- 创建：`gh issue create --title "..." --body "..."`
- 读取：`gh issue view <number> --json number,title,body,labels,comments`
- 列表：`gh issue list --state open --json number,title,body,labels,comments`
- 评论：`gh issue comment <number> --body "..."`
- 添加或移除标签：`gh issue edit <number> --add-label "..."` 或 `--remove-label "..."`
- 关闭：先发表评论说明，再执行 `gh issue close <number>`。

从 Git 远端确定仓库；每个会话首次创建 issue 前使用
`gh repo view --json nameWithOwner` 检查目标。只向用户自己的仓库提交 issue；
若目标并非用户的仓库，先请用户确认。

## 子 issue 和依赖

优先使用 GitHub 原生子 issue 和 issue 依赖；可用时通过
`gh issue create --parent <parent>`、`gh issue edit <parent> --add-sub-issue <child>`、
`gh issue create --blocked-by <number>` 或
`gh issue edit <child> --add-blocked-by <number>` 设置。

若 CLI 版本较旧，可使用 GitHub API；如果仓库不支持这些功能，
在正文顶部使用 `Part of #<parent>` 或 `Blocked by: #<number>`。
所有阻塞项关闭后，issue 才视为解除阻塞。

## Pull request 分诊

PRs as a request surface: no.

## 技能操作约定

- “publish to the issue tracker”：创建 GitHub issue。
- “fetch the relevant ticket”：读取对应 GitHub issue。
- `/wayfinder` 使用标记为 `wayfinder:map` 的 issue 作为地图，
  子 issue 作为工单；优先使用原生依赖，领取时分配给当前用户，
  完成后发表评论、关闭工单并在地图中记录结论。

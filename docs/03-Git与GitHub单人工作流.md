# 单人 Git / GitHub 工作流（从零开始）

> 面向没有团队开发经验、第一次用 Git 做完整项目的人。你只需要记住一句话：**main 永远是可用的，所有改动都在短分支上完成，通过 PR 合并，每个里程碑打一个标签。**
>
> 当前状态：本地仓库已接入 GitHub 公开仓库 `woshibaiwanli/safety-eval-assistant`（`main` 已推送并跟踪 `origin/main`；提交作者 `woshibaiwanli`，邮箱为 GitHub noreply；`main` 已启用分支保护：需 PR、禁强推、禁删除、线性历史、含管理员）。下文第 2–3 章的“远程连接”命令保留作参考；日常流程是 `git switch -c feat/...` → 提交 → `git push -u origin <分支>` → 开 PR（CI 三个检查通过后）→ Squash merge。

## 1. 本项目的分支与提交规则（先记结论）

| 场景 | 分支 | 示例 |
|---|---|---|
| 日常开发新功能 | `feat/<里程碑>-<短描述>` | `feat/m1-auth-login`、`feat/m3-clause-match` |
| 修 Bug | `fix/<范围>-<短描述>` | `fix/rule-score-cap` |
| 只改文档/规划 | `docs/<短描述>` | `docs/plan-review-fix` |
| 重构（不改行为） | `refactor/<范围>-<短描述>` | `refactor/retrieval-service` |
| 测试/构建/CI/杂务 | `test/`、`build/`、`ci/`、`chore/` | `ci/add-backend-tests` |
| 紧急修复（上线后） | `hotfix/<短描述>`（从 `main` 拉） | `hotfix/login-csrf` |

- `main`：只通过 PR 合并，始终保持可运行、可部署；不直接提交，不强制推送。
- 分支尽量短命：一个分支只做一件事，通常 1–5 天合并；不要攒两周再合。
- 合并方式：**Squash and merge**（一个 PR 压成一个提交，历史干净）；合并后删除远程分支。
- 命名小写、用连字符，不带中文、空格、日期。
- 提交信息用 **Conventional Commits**：`<type>(<scope>): <中文或英文简述>`
  - `type`：`feat` 新功能、`fix` 修 Bug、`docs` 文档、`test` 测试、`refactor` 重构、`perf` 性能、`build` 构建、`ci` 流水线、`chore` 杂务。
  - `scope`：`kb`、`retrieval`、`issue`、`rule`、`remediation`、`agent`、`auth`、`web`、`deploy`、`plan` 等。
  - 示例：
    - `docs(plan): 初版项目规划与需求修订说明`
    - `feat(kb): 支持 DOCX 条款解析与校对发布`
    - `fix(rule): 修复按数量计分时单条上限未生效`
    - `test(agent): 补充检索拒答与引用忠实度黄金集`
    - `chore(repo): 初始化本地仓库与忽略规则`
  - 一个提交只做一件事；正文说明“为什么”，不要只写“改了一下”。

## 2. 本地仓库已经做了什么

已在 `D:/Java/aspire/safety-eval-assistant` 执行：

```bash
git init -b main
# 创建 .gitignore / .gitattributes / .editorconfig / 规划文档
git add .
git commit -m "docs(plan): 初始化项目规划与需求修订基线"
```

初始提交只包含文档与仓库配置，**不包含任何业务代码、密钥、真实内部资料**。提交人使用本机 Git 全局配置（`woshiba1wanli` / 当前全局邮箱）。如果仓库以后公开，建议先把提交邮箱改成 GitHub 的 noreply 地址（见 §5.4）。

常用检查命令：

```bash
git status                 # 当前改了什么、在哪个分支
git log --oneline --graph  # 提交历史
git branch -vv             # 本地分支与远程跟踪关系
git remote -v              # 当前远程（现应为空）
```

## 3. 拿到仓库地址后的远程连接（待确认后执行）

### 3.1 前置确认

1. 你提供仓库地址（HTTPS 或 SSH 均可），并确认仓库名（建议 `safety-eval-assistant`）与可见性（**建议先 Private**）。
2. 在 GitHub 上创建仓库时选择 **空仓库**：不要勾选 “Add a README / .gitignore / license”。否则远程会先有一个提交，首次推送会被拒绝，需要额外合并。
3. 本机已安装 Git；GitHub 账号可用。`gh` CLI 未安装，不依赖它；使用 Git 命令行 + 浏览器即可。
4. 认证方式二选一：
   - **HTTPS + Personal Access Token（PAT）**：GitHub → Settings → Developer settings → Personal access tokens → Fine-grained token，只授权目标仓库的 `Contents: Read and write`（以及创建 PR 所需权限）；推送时把 token 当密码输入，由 Windows 凭据管理器保存。不要把 token 写进命令历史、脚本或仓库。
   - **SSH**：`ssh-keygen -t ed25519 -C "你的 GitHub 邮箱"`，把 `~/.ssh/id_ed25519.pub` 加到 GitHub SSH keys；用 `ssh -T git@github.com` 验证。适合长期使用，Windows 下需确保 ssh-agent 已启用。

### 3.2 首次关联与推送

```bash
cd D:/Java/aspire/safety-eval-assistant
git remote add origin <你的仓库地址>     # 例：git@github.com:<账号>/safety-eval-assistant.git
git remote -v                           # 确认 origin 的 fetch/push 地址
git push -u origin main                 # 首次推送并建立 main 的上游跟踪
git branch -vv                          # 应显示 main 跟踪 origin/main
```

推送成功后，在 GitHub 仓库页面确认：默认分支为 `main`；文件数量与本地初始提交一致；没有多余自动生成的文件。

### 3.3 如果远程已有 README 等初始提交

优先删掉远程仓库重建空仓库；如果不方便重建：

```bash
git fetch origin
git pull --rebase origin main --allow-unrelated-histories
# 解决冲突（通常只是 README/.gitignore），git add 后 git rebase --continue
git push -u origin main
```

## 4. 日常开发循环（每个任务照做）

以“实现 M1 登录”为例：

```bash
# 1) 从最新 main 拉新分支
git switch main
git pull --ff-only
git switch -c feat/m1-auth-login

# 2) 小步开发、小步提交（每完成一个可验证的小点就提交）
git status
git diff
git add backend/src/... frontend/src/...
git commit -m "feat(auth): 增加会话登录接口"

# 3) 推送分支（第一次带 -u，之后直接 git push）
git push -u origin feat/m1-auth-login

# 4) 在 GitHub 创建 PR：base=main，compare=feat/m1-auth-login
#    PR 描述写：做了什么、为什么、如何验证、关联 Issue（Closes #12）
# 5) 等 CI 全绿，自己按“自查清单”审一遍，Squash and merge，删除分支

# 6) 回到最新 main
git switch main
git pull --ff-only
git branch -d feat/m1-auth-login
```

### 4.1 提交前自查（30 秒）

- [ ] `git diff --cached` 里没有 `.env`、API Key、密码、真实内部标准、真实评估数据、日志、`node_modules`、`target`、大文件。
- [ ] 只改了这个分支该改的内容；没有顺手格式化无关文件。
- [ ] 代码能编译/测试通过（至少跑过相关测试）。
- [ ] 提交信息符合 `<type>(<scope>): <简述>`。

### 4.2 PR 自查清单（合并前）

- [ ] PR 标题同样是 Conventional Commits 格式；描述里写了验证方式（命令或截图）。
- [ ] CI 全绿；没有跳过测试或禁用的检查。
- [ ] 涉及数据库变更时有 Flyway 迁移文件；涉及接口变更时同步了 OpenAPI/文档。
- [ ] 涉及 AI 输出时检查了 JSON Schema 校验、引用校验、失败降级与人工复核门禁。
- [ ] 没有把“以后再做”的 TODO 偷偷留成阻断缺陷；有遗留时在 PR 里写明并建 Issue。

### 4.3 分支落后于 main 怎么办

```bash
git fetch origin
git switch feat/m1-auth-login
git rebase origin/main
# 如果有冲突：编辑冲突文件 → git add → git rebase --continue；想放弃用 git rebase --abort
git push --force-with-lease origin feat/m1-auth-login   # 只允许对自己的功能分支这样做
```

原则：**永远不要对 `main` 强推**；只在自己的、还没合并的功能分支上 rebase，并且用 `--force-with-lease` 而不是 `--force`。

## 5. GitHub 仓库设置（推送后一次性完成）

1. **默认分支**：Settings → Branches → Default branch 设为 `main`。
2. **分支保护（Branch protection rule → `main`）**：
   - Require a pull request before merging（可要求 0 个批准，因为单人；关键是走 PR）；
   - Require status checks to pass（等 M0 有了 CI 后选 `backend`、`frontend` 检查）；
   - Do not allow bypassing the above settings（可选）；
   - 禁止 force push 和删除分支。
3. **仓库可见性**：先 Private；以后要公开时，先确认：无真实内部资料、无密钥、README 完整、许可证明确（练习项目可不加许可证或选 MIT，需你确认）。
4. **提交邮箱隐私**：如果计划公开仓库，先设置 GitHub noreply 邮箱：
   ```bash
   # 在 GitHub → Settings → Emails 复制 noreply 地址，例如 12345678+username@users.noreply.github.com
   git config user.email "<noreply 地址>"   # 去掉 --global 只影响本项目
   git config user.name "你的 GitHub 用户名"
   ```
   如果已经用真实邮箱推送过，改写历史比较麻烦；最稳妥是在第一次公开前新建一个干净仓库，或接受提交里显示邮箱的事实。
5. **GitHub Milestones 与 Issues**：
   - Milestones 对应 M0–M7，每个 Milestone 写目标与截止周次；
   - 把《项目规划》的 WBS 每条建成 Issue，加标签：`type:feat`、`type:docs`、`area:backend`、`area:frontend`、`area:agent`、`area:deploy`、`priority:P0/P1/P2`；
   - 分支/PR 用 `Closes #<issue>` 自动关闭；每周复盘一次看板（GitHub Projects 可用可不用）。
6. **标签与版本**：每个里程碑完成、验收通过后打标签：
   ```bash
   git switch main && git pull --ff-only
   git tag -a v0.1.0-m1 -m "M1：工程底座、认证与项目档案"
   git push origin v0.1.0-m1
   ```
   - M0 `v0.0.1-m0`（工程脚手架 + CI 可用，若 M0 暂不写代码可只建标签规划）
   - M1 `v0.1.0-m1`、M2 `v0.2.0-m2`、M3 `v0.3.0-m3`、M4 `v0.4.0-m4`、M5 `v0.5.0-m5`（MVP 可演示）、M6 `v0.6.0-m6`、M7 `v1.0.0`。
   - 标签用于标记“可回看的稳定点”，不是发布到生产；需要回退时 `git revert` 或从标签拉 `hotfix` 分支，不重写 `main` 历史。

## 6. 提交节奏建议（适合单人学习）

- **每天开始**：`git switch main && git pull --ff-only`，再切到当天分支。
- **每天结束**：提交并推送当天分支（哪怕还没做完，写 `wip` 也要在功能分支上，PR 先开 Draft）。
- **每完成一个可验证小点**：提交一次。例如“表结构迁移跑通”“接口 200 + 单测通过”“页面能登录”各一次，不要把三天的东西堆成一个巨型提交。
- **每个里程碑结束**：合并所有 PR → 本地干净构建/测试 → 打标签 → 更新 README/CHANGELOG → 在 Milestone 里关闭。
- **提交信息示例**：
  ```text
  feat(rule): 实现按数量计分与单条上限

  - 按计分单位汇总数量并应用上限
  - 区间分返回区间并标记待人工选择
  - 保存规则版本快照，便于追溯
  ```

## 7. 常见坑与处理

| 现象 | 处理 |
|---|---|
| `push` 被拒绝（远程有本地没有的提交） | 先 `git pull --rebase origin main`（功能分支则 rebase `origin/main`），解决冲突后再推；不要 `push -f main` |
| 提交里混入 `.env`/密钥 | **立即在对应平台吊销/轮换密钥**；从提交中移除文件（`git rm --cached`）并提交；若已推送且仓库公开，需重写历史并强推，或直接重建仓库 |
| 改错文件想撤销（未提交） | `git restore <文件>`；已 `add` 用 `git restore --staged <文件>` 再 `git restore <文件>` |
| 提交信息写错（未推送） | `git commit --amend -m "..."`；已经推送则不要改，追加新提交或按团队规范处理 |
| 想暂时保存手上的改动 | `git stash push -m "说明"`；恢复 `git stash pop`（不要长期依赖） |
| 误删本地分支 | `git reflog` 找提交号，`git switch -c <分支> <提交号>` 恢复 |
| Windows 换行符导致整文件改动 | 确认 `.gitattributes` 存在；执行 `git add --renormalize .` 后提交一次规范化 |
| 仓库体积变大 | 不要把 PDF/Word 原件、数据库文件、`node_modules`、构建产物提交；演示大文件放忽略目录或对象存储 |
| 想回退已合并的提交 | `git revert <commit>` 生成反向提交，保留历史；不要 reset 已经推送的 `main` |

## 8. 与 GitHub 连接器的关系（说清楚边界）

- 当前环境里的 GitHub 连接器可以帮助检查账号/仓库，也可以在确认后创建仓库或通过 API 写文件；但**本机 `git push` 使用哪套认证，取决于你本机的 Git 凭据（PAT/SSH）**，连接器不能替代本机凭据配置。
- 因此远程阶段按这个顺序做：
  1. 你确认仓库名、可见性并给出仓库地址；
  2. 必要时用连接器或 GitHub 网页创建空仓库；
  3. 配好本机认证（PAT 或 SSH）；
  4. 本地 `git remote add origin ...` → `git push -u origin main`；
  5. 设置分支保护与 CI；
  6. 以后按 §4 的循环开发。
- 未得到你确认前，不创建远程仓库、不添加 remote、不推送。

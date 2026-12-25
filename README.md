<p><img src="docs/icon.svg" alt="YuiShulker" width="64" height="64" /></p>

# YuiShulker

[English](README.en.md) · 简体中文

面向 **Paper / Folia 26.2+** 的便携潜影盒插件：零数据库、原生 Folia、全链路防刷，可无损替换 AxShulkers。

## 核心亮点

- **零数据库**：不使用 H2 / SQLite / MySQL，也不依赖 NBT-API。潜影盒物品自身的原版容器数据就是唯一存档，不会再出现数据库膨胀到十几 GB 的问题
- **原生 Folia**：不调用旧版全局调度器，界面操作走玩家调度器，箱子读写走方块所属区域调度器；跨线程状态只用并发容器与不可变配置快照
- **全链路防刷**
  - 每位玩家同一时间只能打开 1 个潜影盒，打开期间该潜影盒所在格子完全锁定：点击、Shift、数字键、副手交换、丢弃、双击聚合、创造模式覆写全部拦截
  - 禁止潜影盒套娃（含收纳袋夹带），支持按物品类型与名称关键字设置违禁品；自动跳过带原版 `equippable`（可穿戴）组件的方块帽子/融合头盔
  - 下一 tick 抓取改动快照并提交写回潜影盒；写回前校验运行期会话标记，潜影盒一旦被没收或外力移走就立即清空并关闭界面，绝不留下幽灵物品
  - 关闭、退出、被踢、死亡、换世界或穿越传送门时都会提交最终写回并移除会话标记；插件停用时尽力同步收尾
  - 崩服残留的会话标记会在下次打开或 `/yuishulker clean` 时自动识别并清理
- **顺手交互体验**
  - 打开潜影盒时可直接空手右键下方自己背包里的其他潜影盒无缝切换，无需先退出当前界面
  - 手动关闭潜影盒时，默认回到最初的原版工作方块或共享容器，末影箱需单独开启。连续切盒也只返回一次，不会退回上一个盒子。世界中的方块须仍然有效且距离不超过 8 格
  - 光标拿着潜影盒右键自己背包或末影箱的空槽位，直接原子取出盒内首个非空物品（空盒自动保持原版放入）；右键非空槽位或拿普通物品右键背包/末影箱潜影盒时，支持**双向快捷塞物**（优先合并同类堆叠、满盒提示不互换，且完整经过防套娃与黑名单校验）
  - 开着原版容器或工作方块界面（箱子、木桶、工作台、熔炉、铁砧等）时，也能直接右键下方自己背包里的潜影盒打开或快取；同一只双箱内的不同槽位可由不同玩家同时编辑，实体容器与插件菜单不响应
  - 原生兼容 **Quick Shulker** 客户端 Mod 协议：支持手持/悬停快捷键开潜影盒、开盒状态下直接切盒、再按关闭并自动切回背包（仅响应潜影盒，零 NMS 跨版本兼容）
- **从 AxShulkers 无损切换**：打开潜影盒时自动剥离 `AxShulkers-UUID` 等旧标签，容器物品、名称、附魔等原版数据全部保留
- **可观测**：`/yuishulker status` 实时查看打开数、累计打开次数与拦截次数

## 环境要求

| 项目 | 要求 |
| --- | --- |
| 服务端 | Paper 或 Folia 26.2 及以上 |
| Java | 25 |

## 打开方式

| 方式 | 操作 | 配置开关 | 权限 |
| --- | --- | --- | --- |
| 手持 | 主手或副手拿着潜影盒右键空气 | `opening.from-hand` | `yuishulker.open.hand` |
| 背包 | 在自己的背包、已打开的潜影盒或原版容器/工作方块界面下方自己背包中空手右键潜影盒（支持连续切盒） | `opening.from-inventory` / `opening.from-vanilla-containers` | `yuishulker.open.inventory` |
| 末影箱 | 在自己的末影箱界面中空手右键潜影盒（可选关闭后自动切回末影箱） | `opening.from-enderchest` / `opening.return-to-enderchest` | `yuishulker.open.enderchest` |
| 箱内编辑 | 在单箱、双箱、陷阱箱或木桶内空手右键潜影盒；离容器中心超过 8 格自动保存并关闭 | `opening.edit-in-containers` | `yuishulker.use` + `yuishulker.modify` |
| 箱内只读查看 | 查看只读容器里的潜影盒，或在关闭编辑后查看箱子、木桶里的潜影盒 | `opening.peek-in-containers` | `yuishulker.use` |
| 光标快取 | 光标拿着潜影盒右键自己背包或末影箱的普通空槽位，直接取出首个非空物品 | `opening.cursor-quick-extract` | `yuishulker.open.*` + `yuishulker.modify` |
| 光标双向快塞 | 光标拿潜影盒右键非空槽位，或拿普通物品右键自己背包/末影箱的潜影盒，直接塞入盒内 | `opening.cursor-quick-insert` | `yuishulker.open.*` + `yuishulker.modify` |
| Quick Shulker 快捷键 | 安装 Quick Shulker 客户端后，手持或悬停背包潜影盒按快捷键开盒/切盒，再按当前盒关闭并切回背包 | `opening.quickshulker-protocol` | `yuishulker.open.*` |

共享容器**内部**的潜影盒：仅单/双箱、陷阱箱、木桶内可读写，由零数据库的内存坐标锁保证同一时刻只有一人操作（`opening.edit-in-containers`，默认开启，需 `yuishulker.modify`；关闭时回退到 `opening.peek-in-containers`；无修改权限只能只读预览）；漏斗、发射器、投掷器、方块潜影盒继续只读查看（纯内存快照、零写回）；实体容器与第三方插件自定义菜单不响应。堆叠在一起的潜影盒需要先拆分才能打开。

**服主注意：** 箱内编辑依赖服务端派发漏斗搬运事件。请保持 Paper 世界设置 `hopper.disable-move-event: false`。插件在启用、重载和加载世界时逐个检查，为 `true` 的世界会自动把箱内编辑降级为只读，并在控制台告警一次；降级与读取失败的世界可用 `/yuishulker status` 查看。首次读取失败的世界同样按只读处理；之后一时读取失败则沿用上次结论，并告警提示检查配置文件。

该检查通过 Paper 接口读取**磁盘上的配置文件**，可能与服务器正在使用的运行值不同：改了文件但还没重启时，以运行值为准，插件无法察觉。因此修改该项后请重启服务器，不要只执行 `/yuishulker reload`。已确认禁用的世界会一直保持只读，直到重启服务器或重新加载该世界；不要在改完文件后热重载本插件，那会丢失这一记录。

热卸载插件前建议先关闭编辑开关并执行 `/yuishulker reload`，等活动会话保存完毕。

## 命令

主命令 `/yuishulker`，别名 `/yshulker`、`/ys`。

| 命令 | 说明 | 执行者 |
| --- | --- | --- |
| `/yuishulker return [workstation\|container\|enderchest\|all] [on\|off\|default]` | 查看或单独切换自己的关盒自动返回偏好（零数据库，存于玩家原版数据；权限 `yuishulker.use`） | 玩家 |
| `/yuishulker status` | 查看开关、语言、当前打开数、累计打开与拦截次数，以及箱内编辑被降级为只读的世界 | 玩家 / 控制台 |
| `/yuishulker reload` | 热重载配置与语言文件；关闭总开关时会先安全保存所有打开的潜影盒 | 玩家 / 控制台 |
| `/yuishulker version` | 查看插件版本与运行环境 | 玩家 / 控制台 |
| `/yuishulker clean` | 清理主手潜影盒上的残留会话标记与旧插件标签 | 玩家 |

除 `/yuishulker return` 仅需 `yuishulker.use`（默认全员拥有）外，其余管理命令需要 `yuishulker.admin`。

## 权限

| 权限 | 默认 | 说明 |
| --- | --- | --- |
| `yuishulker.use` | 所有人 | 便携打开潜影盒 |
| `yuishulker.modify` | 所有人 | 修改潜影盒内物品；没有时只能查看 |
| `yuishulker.open.hand` | 所有人 | 手持右键打开 |
| `yuishulker.open.inventory` | 所有人 | 在背包中右键打开 |
| `yuishulker.open.enderchest` | 所有人 | 在末影箱中右键打开 |
| `yuishulker.bypass.cooldown` | OP | 跳过打开冷却 |
| `yuishulker.bypass.blacklist` | OP | 跳过违禁品限制 |
| `yuishulker.bypass.worlds` | OP | 跳过世界限制 |
| `yuishulker.bypass.commands` | OP | 打开潜影盒期间仍可使用指令 |
| `yuishulker.admin` | OP | 使用管理命令 |

## 配置说明

完整注释见 [`config.yml`](src/main/resources/config.yml)，修改后执行 `/yuishulker reload` 生效。

| 配置项 | 默认值 | 说明 |
| --- | --- | --- |
| `enabled` | `true` | 总开关 |
| `language` | `zh_CN` | 语言，内置 `zh_CN`、`en_US`，也可在 `lang/` 下自行添加 |
| `opening.from-hand` | `true` | 手持右键空气打开 |
| `opening.hand-require-sneak` | `false` | 手持打开是否需要潜行 |
| `opening.from-inventory` | `true` | 背包内右键打开 |
| `opening.from-vanilla-containers` | `true` | 开着原版容器/工作方块界面时，允许操作下方自己背包里的潜影盒 |
| `opening.peek-in-containers` | `true` | 在真实世界原版共享容器内空手右键潜影盒只读查看 |
| `opening.edit-in-containers` | `true` | 单/双箱、陷阱箱、木桶内的潜影盒允许读写（需 `yuishulker.modify`，内存坐标锁）；关闭则回退只读查看 |
| `opening.from-enderchest` | `true` | 末影箱内右键打开 |
| `opening.return-to-enderchest` | `false` | 从末影箱打开的潜影盒手动关闭后是否自动切回末影箱 |
| `opening.return-to-workstation` | `true` | 手动关闭后回到工作台、铁砧、熔炉等原版工作方块，不含交易界面和讲台 |
| `opening.return-to-container` | `true` | 手动关闭后回到原共享容器，支持箱内编辑、只读查看和下方背包开盒；编辑时等保存并解锁后再返回 |
| `opening.cursor-quick-extract` | `true` | 光标持盒右键空槽位直接取出首个非空物品 |
| `opening.cursor-quick-insert` | `true` | 光标持盒右键非空槽位或持物右键潜影盒直接塞入盒内 |
| `opening.quickshulker-protocol` | `true` | 兼容 Quick Shulker 客户端 Mod 协议（仅响应潜影盒） |
| `opening.allow-in-creative` | `true` | 创造模式是否可用 |
| `opening.cooldown-ms` | `0` | 打开冷却，单位毫秒 |
| `sounds.open` / `sounds.close` | 原版潜影盒音效 | 留空即关闭 |
| `protection.disable-commands-while-open` | `true` | 打开期间禁止指令 |
| `protection.command-whitelist` | `[]` | 打开期间仍允许的指令 |
| `protection.disable-moving-while-open` | `false` | 移动时自动收起；关闭时不注册移动监听 |
| `protection.disable-shulker-placing` | `false` | 禁止放置潜影盒，开启后右键方块也会打开 |
| `protection.disable-shulker-dispensing` | `false` | 禁止发射器放置潜影盒 |
| `protection.undestroyable-shulkers` | `false` | 潜影盒掉落物免疫岩浆、火焰、仙人掌等伤害 |
| `restrictions.blacklisted-worlds` | `[]` | 禁止便携打开的世界 |
| `restrictions.blacklisted-items` | `[]` | 违禁品，支持 `material` 与 `name-contains` |
| `migration.clean-legacy-tags` | `true` | 自动剥离旧插件标签 |
| `migration.legacy-keys` | `[AxShulkers-UUID]` | 需要剥离的旧标签名 |

## 从 AxShulkers 迁移

1. 停服，移除 AxShulkers 插件，放入 YuiShulker
2. 保持 `migration.clean-legacy-tags: true`，玩家下次打开旧潜影盒时会自动剥离 `AxShulkers-UUID`，物品内容原样保留；管理员也可以手持潜影盒执行 `/yuishulker clean`
3. 确认运行稳定后即可删除 AxShulkers 的数据库文件

> 如果之前在 AxShulkers 中开启过 `enable-obfuscation`，物品内容只保存在它的数据库里，潜影盒物品本身是空的，迁移前请先关闭该选项并让玩家把潜影盒都打开一次

## 构建

```bash
./gradlew clean test build
```

成品位于 `build/libs/YuiShulker-<版本>.jar`，带 `-plain` 后缀的是未打包 Kotlin 运行库的中间产物，不要使用。

## 开源协议

[MIT](LICENSE)

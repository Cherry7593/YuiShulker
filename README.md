# YuiShulker

[English](README.en.md) · 简体中文

面向 **Paper / Folia 26.2+** 的便携潜影盒插件：零数据库、原生 Folia、全链路防刷，可无损替换 AxShulkers。

## 核心亮点

- **零数据库**：不使用 H2 / SQLite / MySQL，也不依赖 NBT-API。潜影盒物品自身的原版容器数据就是唯一存档，不会再出现数据库膨胀到十几 GB 的问题
- **原生 Folia**：不调用旧版全局调度器，所有延迟任务都走玩家自己的调度器；跨线程状态只用并发容器与不可变配置快照
- **全链路防刷**
  - 每位玩家同一时间只能打开 1 个潜影盒，打开期间该潜影盒所在格子完全锁定：点击、Shift、数字键、副手交换、丢弃、双击聚合、创造模式覆写全部拦截
  - 禁止潜影盒套娃（含收纳袋夹带），支持按物品类型与名称关键字设置违禁品；自动跳过带原版 `equippable`（可穿戴）组件的方块帽子/融合头盔
  - 每次改动在下一 tick 实时写回潜影盒；写回前校验运行期会话标记，潜影盒一旦被没收或外力移走就立即清空并关闭界面，绝不留下幽灵物品
  - 关闭、退出、被踢、死亡、换世界、穿越传送门、插件卸载时都会最终写回并移除会话标记，潜影盒上不留任何插件数据
  - 崩服残留的会话标记会在下次打开或 `/yuishulker clean` 时自动识别并清理
- **顺手交互体验**
  - 打开潜影盒时可直接空手右键下方自己背包里的其他潜影盒无缝切换，无需先退出当前界面
  - 可选开启从末影箱打开的潜影盒在手动关闭后自动切回末影箱（默认关闭）
  - 光标拿着潜影盒右键自己背包或末影箱的空槽位，直接原子取出盒内首个非空物品（空盒自动保持原版放入）；右键非空槽位或拿普通物品右键背包/末影箱潜影盒时，支持**双向快捷塞物**（优先合并同类堆叠、满盒提示不互换，且完整经过防套娃与黑名单校验）
  - 开着原版容器或工作方块界面（箱子、木桶、工作台、熔炉、铁砧等）时，也能直接右键下方自己背包里的潜影盒打开或快取；在真实世界原版共享容器（箱子、木桶、潜影盒方块、发射器、投掷器、漏斗）内空手右键潜影盒支持**只读查看**（纯内存快照，零写回、无多人/漏斗冲突），同时自动避开第三方插件菜单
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
| 箱内只读查看 | 在真实世界箱子、木桶、漏斗等原版共享容器内空手右键潜影盒只读查看（想修改请拖入背包） | `opening.peek-in-containers` | `yuishulker.use` |
| 光标快取 | 光标拿着潜影盒右键自己背包或末影箱的普通空槽位，直接取出首个非空物品 | `opening.cursor-quick-extract` | `yuishulker.open.*` + `yuishulker.modify` |
| 光标双向快塞 | 光标拿潜影盒右键非空槽位，或拿普通物品右键自己背包/末影箱的潜影盒，直接塞入盒内 | `opening.cursor-quick-insert` | `yuishulker.open.*` + `yuishulker.modify` |
| Quick Shulker 快捷键 | 安装 Quick Shulker 客户端后，手持或悬停背包潜影盒按快捷键开盒/切盒，再按当前盒关闭并切回背包 | `opening.quickshulker-protocol` | `yuishulker.open.*` |

箱子、木桶、漏斗等共享容器**内部**的潜影盒默认仅开放只读查看（纯内存快照、零写回），从根源上避免多人共享容器与漏斗带来的刷物和冲突；第三方插件自定义菜单中一律不触发。堆叠在一起的潜影盒需要先拆分才能打开。

## 命令

主命令 `/yuishulker`，别名 `/yshulker`、`/ys`。

| 命令 | 说明 | 执行者 |
| --- | --- | --- |
| `/yuishulker status` | 查看开关、语言、当前打开数、累计打开与拦截次数 | 玩家 / 控制台 |
| `/yuishulker reload` | 热重载配置与语言文件；关闭总开关时会先安全保存所有打开的潜影盒 | 玩家 / 控制台 |
| `/yuishulker version` | 查看插件版本与运行环境 | 玩家 / 控制台 |
| `/yuishulker clean` | 清理主手潜影盒上的残留会话标记与旧插件标签 | 玩家 |

以上命令都需要 `yuishulker.admin`。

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
| `opening.from-enderchest` | `true` | 末影箱内右键打开 |
| `opening.return-to-enderchest` | `false` | 从末影箱打开的潜影盒手动关闭后是否自动切回末影箱 |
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

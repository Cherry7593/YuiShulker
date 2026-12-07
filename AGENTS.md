# YuiShulker 开发规范

本仓库继承上级总规范 [`../AGENTS.md`](../AGENTS.md)，并与 `../TSLplugins` 保持相同工程与文案标准。

## 架构红线
- 零数据库：潜影盒物品的原版容器数据是唯一事实源，不引入数据库、NBT-API 或 NMS
- Folia：禁止旧全局调度器，玩家相关任务走 `player.scheduler`；跨线程状态只用并发容器与不可变 `PluginSettings` 快照
- 防刷逻辑放在 `core/` 纯函数中并配单测（`ClickGuard`、`OpenRules`、`SessionLifecycle`、`TokenClassifier`）；`session/`、`listener/` 只做 Bukkit 适配
- 旧标签剥离只经 `ItemStack.serializeAsBytes()` / `deserializeBytes()` 与 `legacy/` 下的 NBT 编解码
- 玩家可见文案只写在 `lang/zh_CN.yml` 与 `lang/en_US.yml`，两份键集必须对称；高频反馈走 ActionBar，其余走带前缀的聊天

## 本地验证
```bash
./gradlew clean test build
```
成品位于 `build/libs/`（取不带 `-plain` 后缀的 Shadow Jar）。

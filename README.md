# TSL 独立插件标准脚手架

复制本目录即可快速开新插件（Java 25 + Kotlin 2.4.21 + Paper/Folia 26.2+ + Shadow + Folia 红线测试）。

## 新建步骤
1. 复制 `_template` 为新插件目录名（例如 `YuiXxx`）。
2. 全局替换：`YuiShulker`、`yuishulker`、`org.tsl.yuishulker`、`YuiShulkerPlugin`。
3. 运行 `./gradlew test build` 确认脚手架门禁通过。
4. 初始化 Git：`git init && git add . && git commit -m "chore: init plugin scaffold"`。

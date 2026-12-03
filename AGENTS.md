# TSL Hub 通用包维护

- 面向 TSL 官方进服范围 **1.21.x–26.3**，发布一个 `TSLHub-<插件版本>-MC1.21.x-26.3-Universal.jar`。完整版本矩阵锁定在 `build-targets/universal.json`，目前共 17 个正式版本。按游戏与可选模组能力启用功能，禁止只修改元数据声明兼容。
- 共用业务代码位于 `src/main/java`。原生接口差异放在 `src/versions/<版本>/java`；1.21.x 通过 `compat_source.py`、`src/legacy` 生成适配代码，并用官方映射与 Loom 转为生产 intermediary 命名空间。旧版编译为 Java 21，26.x 为 Java 25。
- `python3 build.py` 默认构建通用包，不安装。内部保留按版本构建用于开发检查，不能把内部模块当作用户安装包分发。SQLite 驱动在外层仅打包一次。
- `python3 release.py --publish` 构建、检查所有 17 个客户端的真实 Fabric 选择和类加载、可选投影/打印器、登录取货、更新和本地原理图解析，再原子发布。验证必须匹配构建的源码和 JAR 指纹。
- 统一更新源 `https://github.com/Damomo11/cloud-store-mod/releases/download/tslhub-updates/latest.json`，版本安装包位于 `tslhub-v<插件版本>` Release。独立更新频道 `tslhub-updates` 不改变原 Cloud Store 的 Latest 发布。个人服务器 `/tsl-hub/universal/latest.json` 仅用于旧客户端迁移。旧的 `/26.1.2/latest.json`、`/26.3/latest.json` 和根 `/latest.json` 保留一次性 `0.10.0-compat` 桥接包，使已安装的严格单版本更新器迁移到通用源；后续发布保留这两个桥接包，不持续发布分版本的新插件。`python3 release.py --publish --migrate-server` 先验证 GitHub 下载再更新旧入口；后续普通发布仅用 `--publish`。源码使用独立 `tslhub-universal` 分支，推送与发布均不得改写原有版本分支或已发布安装包。
- 已发布相同版本 JAR 不得覆盖；修改必须递增插件版本并补充更新记录。保留其他 AI 的本地改动，构建使用冻结快照，并检查构建期间源码没有变化。
- Litematica 是可选集成。云仓材料导入不依赖打印器，不上传原理图，只提交物品与数量。导入只生成清单/预览，取货须由玩家确认，半盒和杂盒按目标物品拆取，不直接提交来源盒子的指纹。
- 不修改、安装、退出或重启用户现有游戏客户端，除非用户为当次任务明确授权。兼容检查使用项目下隔离目录，不启动游戏窗口。
- 编码遵循用户的 `karpathy-guidelines`。

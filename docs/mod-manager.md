# Hub 插件管理

首批目录适配 MC 26.3，包含 MaLiLib、Litematica、EMT 打印器、Tweakeroo 和 Mod Menu。在 Hub 打开「插件管理」，可一键补齐自动建造套件，也可单独安装、更新或卸载。变更在完全退出 Minecraft 后应用；退出前可撤销。若安装失败，插件管理页显示失败原因，旧文件备份保留在实例的 `config/flight-console/mod-manager/backups/`。

## 离线暂存与验证

```sh
python3 publish-mod-catalog.py --stage-only --source-dir /path/to/mods --stage-dir build/releases
python3 test-mod-manager.py --require-https
```

暂存工具只读源目录。`mods-catalog-26.3.json` 可通过 `--config` 替换：每条记录用 `filePattern` 匹配唯一 JAR，声明逻辑 `id`、外层 `packageId`、精确 `version` 及 `minecraft` 列表。同一逻辑 ID 可为不同游戏版本配置不同的文件，适配范围不可重叠。EMT 的逻辑 ID 来自外层声明的内嵌 JAR；外层与内层版本都必须匹配。

部署脚本把 `mods/` 写入与 Hub 共用的新快照，与通用包部署共用锁；旧 JAR 以硬链接保留，同名文件不得换内容。目录、版本清单和校验清单各快照独立。只有显式传入 `--publish` 才会访问发布服务器；日常验证使用 `--stage-only`。沙箱禁止回环监听时，默认测试会报告跳过真实 TLS，并使用进程内 HTTP 响应测试相同客户端校验路径。宿主机上用 `--require-https` 强制验证真实回环 TLS。

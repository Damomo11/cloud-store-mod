# 自动建造：无头闭环回放

在 `flight-console` 目录运行；使用项目已有的离线目标类路径和 Java 25。入口先从当前源码重新编译施工控制器，再编译测试设备。既不打开游戏窗口，也不读取存档或访问真实云仓。

```sh
python3 test-build-sim.py --minecraft 26.3
python3 test-build-sim.py --minecraft 26.1.2
python3 test-build-sim.py --scenario fuzz --seeds 36 --max-ticks 25000
python3 test-build-sim.py --minecraft all --litematic /path/to/build.litematic --latency 1:4 --loss 0.1
```

`--scenario` 还可选 `normal`、`tricky_blocks`、`fault_storm`、`supply_refill`、`redline_l3`、`stateless_recovery` 和 `executor_interactions`。默认 `all` 包含这七项、24 个固定 fuzz 种子，以及一个 100 层的吞吐用例。`--max-ticks` 是每一局的硬上限；低于默认 25000 时不运行额外的吞吐用例。`--litematic` 单独回放所选文件，不和内置剧本混跑。修改网络参数可能有意破坏某个具名剧本的不变量；默认值为验收基线。

## 测量什么

- 一个 tick 推进 50 ms 游戏时间，不 `sleep`。倍率是 `ticks × 50 ms / 实测闭环耗时`，不包括 javac、JVM 和注册表启动。吞吐用例在同一工程连续跑过 10,001 个活动 tick 后还须完成所有目标，不能用停工后的空转充数。
- 生产 `BuildReconciler` 裁决安全、投影、补给、姿态与施工；`BuildPlacementExecutor` 使用实际玩家库存、支撑面试算、V3 编码和游戏交互入口。仿真端解码收到的点击、施加故障并发回服务端证据，不代替执行器选择目标。测试 JVM 的 accessor 只转发到原版 `BlockItem.getPlacementState`，不启动 Fabric 或改写游戏文件。飞行读取生产控制器下发的 `Input`、朝向和原版骑乘输入；按飞行属性加速、0.91 阻尼积分。实体尺寸和驾驶位按现场 1.4 格乐魂与 6.5 格交互距离建模（见 `happy-ghast-builder.md`）。撞墙和仅骑手头顶有遮挡分别经过真实方块形状与碰撞检测。
- 服务端与客户端分开保存方块状态。结束时按服务端结果逐格核对：正常格必须匹配，未完成格必须有遗留原因。丢回执可由区块快照补证；客户端预测不能替代回执。缺料、延迟、回滚与坐骑漂移发生在工作流运行中，而不是先改成预期的最终状态。
- 红线分别从未结清的 `0/863`、受伤和原单越权触发；从首次可判定的 tick 验证 `PAUSED`，检查原单未重发。`566/629` 使用已授权处理部分交付的旧单，核对实收 566、缺口 63 后继续施工。
- 本地原理图用原生压缩 NBT 和 Litematica 位数组解码，多区、负尺寸、方块属性按目标版本注册表读取。区域保留相对位置，最低目标通常平移至 Y64 并铺测试支撑。限制为 128 MiB 解压数据、800 万区域体素、50 万个非空气目标；未知方块、冲突区域或超过世界范围会报错。回放不是完整服务端：不模拟红石、实体 AI、方块实体 NBT 或任意模组规则，也不代替隔离 Fabric 环境的 EMT 接口测试。

`test.py` 在每个目标版本自动运行默认套件。需要在无监听权限的环境隔离运行版本专项时，使用 `python3 test.py --minecraft all --targets-only`；它不代替共享登录及 HTTP 服务测试。

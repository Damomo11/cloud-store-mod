# 自动建造：无头闭环回放

在 `flight-console` 目录使用 Java 25 和项目已构建的离线目标依赖运行。每次回放都在独立临时目录编译当前完整生产源码、对应版本的覆盖文件和仿真设备。构建缓存只提供依赖和版本常量。回放使用自己的内存世界和模拟云仓。

```sh
python3 test-build-sim.py --minecraft 26.3
python3 test-build-sim.py --minecraft 26.1.2
python3 test-build-sim.py --minecraft all --scenario environment
python3 test-build-sim.py --minecraft all --scenario supply_regressions
python3 test-build-sim.py --minecraft all --scenario route_regressions
python3 test-build-sim.py --minecraft all --scenario layer_optimizations
python3 test-build-sim.py --scenario fuzz --seeds 36 --max-ticks 25000
python3 test-build-sim.py --minecraft all --litematic /path/to/build.litematic --latency 1:4 --loss 0.1
```

`--scenario` 可选 `normal`、`tricky_blocks`、`fault_storm`、`supply_refill`、`supply_regressions`、`route_regressions`、`redline_l3`、`stateless_recovery`、`executor_interactions`、`environment` 和 `fuzz`。`supply_regressions` 检查珊瑚扇和告示牌首次放置、单格补货上限、散装潜影盒建材、空桶合并、单槽分步含水施工及堆肥桶安全延后。`route_regressions` 检查成排双箱的两次原生放置与服务端合箱回执、屋檐上下的两段式切层，以及飞行中出现新遮挡时排除失败柱位再入层。默认 `all` 包含环境自检、上述建造剧本、24 个固定随机种子和 150 层吞吐用例。`--max-ticks` 是每次施工的硬上限。设为 25000 以下会跳过额外的吞吐用例。`--litematic` 单独回放所选文件。网络故障剧本按默认参数验收。

## 测量什么

- `supply_regressions` 中的 `tracked_retry` 使用 `withdrawRequestVersion=1`。首个请求超时并迟到，生产客户端从 `/api/action/withdraw/status` 查到 `not_found` 后重新报价、用原 ID 重试，随后轮询 `running` 和 `delivered`。两次提交只扣一次账、发一次货；终态回执与背包实收必须一致。
- `environment` 重现 0704 云杉门上半格的回执先于换批到达，以及最终扫描期间的迟到回执和回滚；独立核对服务端匹配格与遗留格，只有客户端预测而没有回执的格必须保留。
- `supply_regressions` 用独立的原版服务端菜单执行延迟点击。合并每击等待对应槽位和光标的服务端回包；任何一项缺失超过 80 tick、第二击取消、全量刷新、外来拾取、换窗或换代都必须停手，不用争议空位报价和下单。菜单槽 9、35、36、44 的用例同时核对组件和权威总量。
- `route_regressions` 的容器点击对照会真的打开模拟界面；施工应选安全支撑，或只延后该格。`v3_silent` 在模拟服关闭 V3 且不发方块回执，检查连续三次无进展后能用定点原生放置完成后续楼层。
- `layer_optimizations` 检查无支撑目标在本层规划领料前延后、侧墙依赖仍在本层施工、上层落地后补挂，并报告两种航线的 35 格停靠速度、0.4 格下降耗时以及高平面和局部抬升的路线选择。速度用例按已有现场回归的乐魂加速度配置模拟坐骑。
- 一个 tick 推进 50 ms 游戏时间。倍率是 `ticks × 50 ms / 实测闭环耗时`。计时从施工开始，同一工程须实际运行至少 10,001 个活动 tick 并完成所有目标。
- 生产 `BuildReconciler` 裁决安全、投影、补给、姿态与施工；`BuildPlacementExecutor` 使用实际玩家库存、支撑面试算、V3 编码和游戏交互入口。仿真端解码收到的点击、施加故障并发回服务端证据，不代替执行器选择目标。测试 JVM 的 accessor 只转发到原版 `BlockItem.getPlacementState`，不启动 Fabric 或改写游戏文件。飞行读取生产控制器下发的 `Input`、朝向和原版骑乘输入；按飞行属性加速、0.91 阻尼积分。实体尺寸和驾驶位按现场 1.4 格乐魂与 6.5 格交互距离建模（见 `happy-ghast-builder.md`）。撞墙和仅骑手头顶有遮挡分别经过真实方块形状与碰撞检测。
- 启动时用目标版本自带的原版数据包加载方块标签和物品组件。飞行按键、视角和方块点击按发送顺序经过同一延迟队列。服务器收到点击时，使用当时的玩家位置、交互距离、支撑和方块状态进行试放。`--loss` 作用于模拟的摆放请求和方块回执。丢失的回执可以由后续区块快照补证。
- 导入投影逐格核对服务端最终状态。任何未建成的位置都会导致进程报错并输出坐标、目标状态、实物状态和遗留原因。两个内置特殊交互剧本各有一个故意缺少支撑的按钮，仅在指定坐标验收这项预期遗留。`environment` 同时回放泥土上的树苗和石头上的树苗，分别核对成功和失败结果。
- 红线分别从未结清的 `0/863`、受伤和原单越权触发；从首次可判定的 tick 验证 `PAUSED`，检查原单未重发。`566/629` 使用已授权处理部分交付的旧单，核对实收 566、缺口 63 后继续施工。
- 本地原理图用原生压缩 NBT 和 Litematica 位数组解码，多区、负尺寸、方块属性按目标版本注册表读取。区域保留相对位置，最低目标通常平移至 Y64 并铺测试支撑。限制为 128 MiB 解压数据、800 万区域体素、50 万个非空气目标；未知方块、冲突区域或超过世界范围会报错。回放不是完整服务端：不模拟红石、实体 AI、方块实体 NBT 或任意模组规则，也不代替隔离 Fabric 环境的 EMT 接口测试。

`test.py` 在每个目标版本自动运行默认套件。需要在无监听权限的环境隔离运行版本专项时，使用 `python3 test.py --minecraft all --targets-only`；它不代替共享登录及 HTTP 服务测试。

`python3 test-build-sim.py --minecraft all --scenario checkpoint_c` 使用两版实际的 Litematica `MaterialCache`。断言覆盖带字告示牌的支撑禁挖、无单步放置动作时的 `CELL_DEFER` 与云仓订单，以及墙面双形态物品和含水楼梯的正常施工。

## 千建筑压测：第二批现场回放

2026-12-10，使用千建筑语料的 `BatchBenchRunner` 串行回放下列七座，延迟 0–2 ticks、无丢包、每座最多 30,000 ticks / 15 秒。表中毫秒为施工闭环墙钟时间，不含 JVM 启动、编译或原理图解码。14 次回放均为 `COMPLETE`；该状态允许服务端未确认的方块进入遗留清单，不等于逐格建成。

| 样本 | 26.3（ms） | 26.1.2（ms） | 已确认 / 目标（两版相同） |
|---|---:|---:|---:|
| 0324 hoglin farm | 434 | 440 | 412 / 423 |
| 0346 honey & wax | 411 | 392 | 471 / 477 |
| 0722 moss farm | 1,421 | 1,274 | 4,269 / 4,358 |
| 0634 house | 973 | 900 | 2,364 / 2,376 |
| 0592 raid farm | 395 | 324 | 1,547 / 1,757 |
| 0469 mud farm | 235 | 188 | 896 / 900 |
| 0583 mud & concrete | 428 | 374 | 1,596 / 1,600 |

26.3 修前：0324 在 15,182 ms 内对 51 个坐标做了 121 次搜索（全部 `NO_VIEW`）；0346 在 15,146 ms 内对 47 个坐标做了 119 次（113 次 `NO_VIEW`）。主要重复目标是双箱：原版先放出朝向正确的单箱，第二半放置才合箱。修后两版分别只需 0、21 次搜索；单箱回执仍不算双箱完成。0634 在两版各执行了两次侧移切层。0469、0583 在第一批修复后已能完成，本次修前和修后 `print_stalled` 都为 0，各有 4 个等待环境生成的遗留格；0346 两版各有 2 次停滞后继续推进，并未循环。

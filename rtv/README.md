# 轻境 · RTV 真人试穿

在同一台 NVIDIA 电脑上打开轻境和 RTV。Windows 浏览器负责相机和视频选择，Ubuntu 或 WSL2 负责模型推理与导出。浏览器只连接 `127.0.0.1:8788`，视频不经过 Spring Boot，也不需要云端换装密钥。

## 最快拍到第一条片

1. 用下方步骤准备运行环境和默认三款，打开 [真人试穿](http://localhost:5173/try-on)。
2. 先选「雪山印花黑 T」找好光线和机位，再选「长款外套」或「汉服」拍全身。穿合身、纯色、低反光的打底，避免宽大原衣露在外面。一个人入镜，固定相机，背景尽量简洁。
3. 点「开启相机」，用分界线比较同一帧。等模型稳定后点「录 8 秒原片」。也可以用手机竖拍一段完整的原视频，在「视频成片」里选择文件。
4. 录制时先站定约两秒，然后小幅左右转身，抬起一只手，最后回正。录满 8 秒后，点「视频成片」里的「下载原片」。相机预览为镜像，录下的是相机原始方向。
5. 先用「原片对照」生成一条，左边原片、右边试穿。保留原片，切到「双款同屏」，选长款外套和汉服，再生成一条。两次模型推理串行执行，画面按同一帧号合成。适合展示同一动作下不同衣摆的变化。
6. 看成片下方的有效帧数。未识别到人的帧保留原片，完全没有效果时不返回成片。需要的 MP4 及时下载，更换素材、离开页面或重新生成可能释放上一次结果。导出的是静音视频，可另配旁白。

相机模式只显示当下推理结果，每秒返回的帧数由实际硬件决定。成片模式逐帧处理，可慢于播放速度。录屏或剪辑时请分清“实时相机”和“视频成片”。两者均以试穿效果展示为目标，不能推断尺寸或松紧。

## 原片与成片保存在哪里

| 操作 | 保存位置和内容 |
| --- | --- |
| 录 8 秒原片 | 浏览器当前页面临时持有相机原片，不含试穿效果和声音。录制期间请保持页面可见。刷新、离开、更换或移除前请先下载 |
| 下载原片 | 在 Windows 打开页面时，由 Windows 浏览器保存至下载目录或所选位置。文件名为 `lightness-original-年月日时分秒`，扩展名按实际录制格式为 `.webm` 或 `.mp4` |
| 生成试穿视频 | 同机的 Linux 推理服务会临时接收原片，在 `$QJ_RTV_HOME/jobs` 下处理，正常完成或取消时清理任务目录 |
| 下载 MP4 | 浏览器单独保存带试穿效果的成片。下载成片不会顺便保存原片 |

录制完成后可以直接下载原片，无需先生成试穿视频。使用 Edge 或 Chrome 时，可按 `Ctrl+J` 查找已经下载的文件。页面没有原片历史列表。

## 摄像头更新后如何对照

1. 更新源码后重启 RTV 服务，浏览器刷新「真人试穿」。原来通过 Mesa 启动的电脑继续使用 `-Mesa`，无需重新下载模型。
2. 选择「雪山印花黑 T」，双臂从自然下垂抬到肩膀上方再放下。观察衣服以外的墙面和两侧背景。图层严重异常时页面会提示「衣物轮廓异常」，该帧显示原片。
3. 换「长款外套」，直立、小幅前倾再回正，让一只手经过胸前。对照正常领口、手部遮挡和衣服中间不规则的透明缺口。汉服宽袖和裙摆不使用上衣的轮廓限制。
4. 在固定机位分别试「流畅预览」和「精细预览」。展开「查看耗时明细」可以复制不含画面的耗时统计。两种预览档位都不改变原片录制规格。

## 队友电脑首次准备

目标环境为 Ubuntu 22.04 或 24.04 x86-64、Python 3.10 至 3.12、NVIDIA 驱动、可用的 CUDA 和 EGL。RTX 4060 是部署目标，实际显存、帧率及驱动兼容性尚待目标机确认。模型会按件加载，双款导出也只同时保留一件衣服的生成器。建议预留至少 25 GB 可用磁盘空间供 Python 环境、仓库、模型和视频中间文件使用。训练自有衣物需要另留空间。

### Windows 与 WSL2

安装支持 WSL 的 NVIDIA Windows 驱动，按 [微软的 CUDA on WSL 指引](https://learn.microsoft.com/windows/ai/directml/gpu-cuda-in-wsl) 准备 WSL2 Ubuntu。已有 Ubuntu 的队员可直接打开该发行版。尚未安装时，在管理员 PowerShell 执行下行，按 Windows 提示重启、创建 Linux 用户。

```powershell
wsl --install -d Ubuntu-24.04
```

以下命令在 **Ubuntu 终端**执行。原生 Ubuntu 用户从这里开始。

```bash
sudo apt-get update
sudo apt-get install -y git git-lfs build-essential python3-dev python3-venv ffmpeg libegl1 libegl-mesa0 libgl1 libgl1-mesa-dri libglib2.0-0
```

Windows 用户回到项目根目录的 PowerShell。若发行版名称不同，请替换 `Ubuntu-24.04`，也可以不填 `-Distro` 使用默认发行版。

```powershell
.\rtv\rtv.ps1 -Action setup -Distro Ubuntu-24.04
.\rtv\rtv.ps1 -Action start -Distro Ubuntu-24.04
```

### 直接用 Ubuntu 终端

原生 Ubuntu 和 WSL2 都可以走这条路径，和上面的 PowerShell 入口二选一。先进入项目的 `rtv` 目录。

```bash
bash setup.sh
bash start.sh
```

安装脚本使用独立虚拟环境。默认存放在 Linux 用户目录的 `~/.local/share/qingjing-rtv`。如需更换位置，在执行各个脚本前设置相同的 `QJ_RTV_HOME`。首次安装会下载固定版本的 RTV、ROMP、Detectron2、PyTorch CUDA 12.1 运行包及模型，并编译原生扩展。安装期间需要能访问 GitHub、PyTorch、PyPI、Hugging Face 和 Meta 模型站点。

### 每次使用

1. 在 `rtv` 目录运行 `bash start.sh`，或者在项目根目录通过 PowerShell 运行 `.\rtv\rtv.ps1`。保持该终端打开。
2. 另开终端，沿用轻境的方式启动前端。首次使用在 `frontend` 中执行 `yarn install --frozen-lockfile`，然后执行 `yarn dev --host localhost --port 5173 --strictPort`。使用登录、衣橱或推荐等功能时，另按主项目说明启动 Java 后端和数据库。
3. 浏览器访问 [localhost:5173/try-on](http://localhost:5173/try-on)。也支持本机 4173 预览端口和 127.0.0.1。请使用浏览器允许摄像头访问的本机地址。只启用一份 RTV 服务，关闭窗口或在终端按 Ctrl+C 可结束服务。
4. 使用普通衣橱照片搭配时，进入[搭配工作台](http://localhost:5173/mirror)。工作台使用单品图片排版，无需启动 RTV。实时试穿和视频导出均需要本机推理服务。

## 款式和模型

[权重清单](garments.json) 固定到作者发布的版本。默认安装长款外套、汉服和雪山印花黑 T，三份生成器合计约 2.21 GB，另有共用的人体模型和依赖。模型下载脚本按发布清单核对衣物文件大小及 SHA-256。体积大的权重不随本项目提交。

| ID | 衣物 | 处理方式 |
| --- | --- | --- |
| `coat`、`han` | 长款外套、汉服 | 全身连续帧模型，优先全身竖拍 |
| `lab_03`、`lab_04`、`lab_07` | 雪山印花黑 T、白色圆领 T 恤、深灰 Polo 衫 | 上半身模型 |
| `jin_17`、`jin_18`、`jin_22` | 玫红褶裥衬衫、蝴蝶结针织衫、米色西装与飘带衬衫 | 上半身模型 |

在 `rtv` 目录下用以下任一命令补充衣物，然后在页面点击「重新连接」。使用 Windows 启动脚本时，对应命令为 `.\rtv\rtv.ps1 -Action models -Models all`。

```bash
bash models.sh jin_18 jin_22
bash models.sh all
```

## 接入队伍自己训练的上衣

预训练权重与具体实物绑定，公开的 `coat` 对应作者的外套。轻境原有的灰色双面呢大衣没有因此获得同款模型。自有款入口用于 RTV 上半身生成器，不能把普通 PNG、其他项目的模型或全身序列权重改名后导入。

以下命令在 Ubuntu 的 `rtv` 目录运行。先停止推理服务，让出显存。

**已有上衣权重**时，可以直接登记。只导入队伍自己训练或来源可信的文件。缩略图可省略，使用时提供 JPG。

```bash
source env.sh
"$PY" wardrobe.py import --key team_jacket --name "队服外套" \
  --weights "$HOME/material/latest_net_G.pth" --photo "$HOME/material/jacket.jpg"
```

**只有实物**时，按照[作者的训练流程](https://github.com/ZaiqiangWu/RTV/blob/dd165d5f55508ec98a9d6c5d105b8415f95802ec/training_instructions.md)拍穿着视频并准备逐帧衣物掩码。保持人物在画面中，尽量覆盖正面、转动和抬臂等动作。掩码目录内放与原片逐帧对应、按顺序命名的 PNG，只标记目标衣物。视频分割可参考作者推荐的 [muggled_sam](https://github.com/heyoeyo/muggled_sam)。

```bash
source env.sh
"$PY" wardrobe.py train --key team_jacket --name "队服外套" \
  --video "$HOME/material/wearing.mp4" --masks "$HOME/material/masks" \
  --photo "$HOME/material/jacket.jpg" --batch-size 1
```

训练命令调用上游的数据集生成与训练脚本，成功后登记最新生成器。默认批量为 1，训练是否能放进队友的显存仍需独立确认。若训练资源不足，可以在其他合适的显卡上训练后只导入生成器。不要将服装参考图当作已训练权重。

登记会写入本机 `garments.local.json` 及运行环境的衣物目录，不修改数据库。重启 RTV 后，登录轻境，在衣橱上衣或外套卡片上点「RTV」，选中自己训练的模型，再点「关联所选自有款」。手动关联仅保存在当前浏览器下的对应账号和单品中。原始图片与其他账号的关联不变。

从推荐卡进入时，页面优先选择已关联的自有款。若没有可用关联，会显示独立训练款。只有推荐中的单品与实际生效的自有款匹配，才会记录一次试穿。

## 数据和运行边界

- 相机只采集视频，不取麦克风。浏览器用 WebSocket 逐帧向同机推理服务发送 JPEG，收到透明衣物图层后叠加在同一次曝光的相机画面上。关闭、离页或切换标签会停止相机。
- 视频模式支持单个 MP4、MOV、M4V 或 WebM，文件最大 250 MB、时长最多 60 秒，单边最多 4096 像素且不超过 900 万像素。输出是 H.264 静音 MP4，变帧率素材会归一为固定帧率，最高 30 帧 / 秒。单款最长边不超过 1920 像素，双画面每侧宽度不超过 1080 像素。输出上限为 500 MB。
- 推理服务只监听回环地址，拒绝非本机页面来源。任务独占显卡，双款会先在临时目录写入第一款，再与第二款逐帧配对。正常结束、取消或断开后释放任务目录。异常断电或强制终止可能在 `$QJ_RTV_HOME/jobs` 留下素材。请勿把运行环境和真人视频提交到仓库。
- 有效帧表示衣物图层通过轮廓和可见面积筛选，不代表衣服准确率或尺码匹配程度。实时帧率只计入实际显示的有效试穿帧。导出文件的播放帧率另行计算。

## 常见情况

| 现象 | 处理方式 |
| --- | --- |
| 页面提示未连接 | 浏览器和 RTV 应在同一台电脑。使用 localhost 的 5173 或 4173 端口，保持推理终端运行。WSL2 需要本机端口转发可用 |
| CUDA 不可用 | 优先确认 Windows 的 NVIDIA 驱动含 WSL 支持，避免把系统 Anaconda 的 CPU 版 PyTorch 用作本项目环境 |
| 无法初始化 EGL | 在 Ubuntu 的 `rtv` 目录改用 `QJ_EGL=mesa bash start.sh`，或在 Windows 项目根目录用 `.\rtv\rtv.ps1 -Mesa`。这会改用 Mesa 画中间网格，模型仍使用 CUDA。若仍不兼容，可在原生 Ubuntu 部署 |
| 编译 Detectron2 出错 | 参阅[官方安装说明](https://detectron2.readthedocs.io/en/latest/tutorials/install.html)。若机器装了 CUDA 工具包，检查它与 PyTorch 的 CUDA 版本是否一致。内存紧张可用 `MAX_JOBS=1 bash setup.sh` |
| 服装切换慢或显存不足 | 先关闭其他占用显存的程序。单独选一件上衣，避免并行启动训练和推理。缩短视频主要节省总时间和磁盘，不保证降低模型峰值显存 |
| 试穿画面露出原衣 | RTV 会把生成的服装覆盖在人物上。改用贴身内搭并保持目标部位入镜。大幅转身、遮挡、快速移动时仍可能出现误差 |

## 参赛展示和来源

RTV 的人体估计和逐款生成模型来自 [ZaiqiangWu/RTV](https://github.com/ZaiqiangWu/RTV/tree/dd165d5f55508ec98a9d6c5d105b8415f95802ec)。项目沿用它的上半身和全身推理接口，轻境实现了衣橱绑定、同帧实时对照、顺序加载、导出边缘处理、双款同步合成与有效帧反馈。展示时可按这两部分介绍贡献。

- [上游代码许可](https://github.com/ZaiqiangWu/RTV/blob/dd165d5f55508ec98a9d6c5d105b8415f95802ec/LICENSE) 含非商业使用限制。另请分别核对 [衣物模型](https://huggingface.co/wuzaiqiang/rtv_ckpts/tree/main)、[ROMP](https://github.com/ZaiqiangWu/ROMP)、[SMPL 模型许可](https://smpl.is.tue.mpg.de/modellicense.html) 和素材授权。公开视频前确认比赛及平台对演示、转载和商业化的条款，取得出镜者同意，避免拍到他人隐私。
- 论文包括 [宽松衣物的时序一致性](https://arxiv.org/abs/2506.12348) 和 [按件采集训练数据](https://arxiv.org/abs/2506.10468)。片尾建议注明作者、项目名以及实际使用的样衣来源。
- 依赖安装使用 [PyTorch 历史版本](https://pytorch.org/get-started/previous-versions/) 的 CUDA 12.1 组合。Windows 的 WSL2、EGL 和 4060 实测结果尚未取得。本次仅交付源码和部署说明。

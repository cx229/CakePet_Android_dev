# CakePet 安卓界面规范

## 新页面如何接入

页面使用 Theme.CakePet.FullscreenTitle。正文背景用 cp_bg，内容卡片用 card_bg。顶部依次放状态栏占位、标题栏和可滚动内容。参考 activity_about.xml 的返回按钮和 activity_settings.xml 的双行标题。动态页面参照 PersonalizationSettingsActivity 复用 include_module_header 和 SettingsRippleRow。

| 元素 | 共用资源或组件 | 交互约定 |
| --- | --- | --- |
| 系统栏、页头 | CakeStatusInset、CakeTopBar、CakeBack | 延续宿主现有的系统栏高度计算，避免重复留白。长标题让位于返回和保存。 |
| 分组标题 | CakeSection、include_module_header | 同层对齐，标题和说明分开，右侧可放当前值。 |
| 设置行 | SettingsOptionTitle、SettingsOptionNote、SettingsOptionSub、SettingsSwitchRow | 可以展开的行由 SettingsFoldController 管理。点击标题折叠，开关负责改变设置。子项通过缩进和竖线标识归属。 |
| 数字、枚举 | SettingsValueInput、SettingsBoundInput、SettingsSpinnerBinder | 允许直接输入，保留范围校验和默认值。 |
| 悬浮菜单 | CakeSheetHeading、CakeAction、CakeAction.Primary、CakeAction.Danger | 操作前显示目标角色。并列操作放在横向 LinearLayout 中等分宽度。危险操作注明影响范围。 |
| 编辑器 | StudioStyle、LookStudio | 预览、播放控制、分类、应用范围和参数依次排列。横屏可用宽度达到 600dp 且宽大于高时切成双栏。 |

## 颜色与状态

- 颜色在 values/colors.xml 和 values-night/colors.xml 中成对定义。标题、正文、辅助信息对应 cp_title、cp_text、cp_note。实心主操作同时使用 cp_btn_primary_bg 和 cp_btn_primary_text。
- 首页用橙粉渐变，形象预览过渡到淡紫。薄荷、杏色、蓝色分别对应已召唤、已隐藏、未召唤，同时显示文字。隐藏保留角色实例，单独显示不改变其他角色。
- 主题属于软件。Activity 使用应用主题，Service 通过 menuContext() 取得一致的资源。悬浮窗操作使用来源角色的 roleId。常规操作更新现有视图，切换主题时才重新加载主题资源。
- 新增颜色先查语义相同的资源。全局间距、圆角和字级放在 values/dimens.xml，横屏差异在 values-land 覆写。

## 新增形象参数

先确定参数影响基础形象、动作、多个动作还是指定帧。用 LookSelection 定位写入对象。用 heading 建立分组，再将滑杆、色块或选项加入 details。独立的操作应放回 sections。折叠状态和滚动位置只属于本次编辑，不写进素材包。缩略图用 StudioArt 按需加载。左右眼共用一组预设，切换目标眼不写入数据。

## 回归检查

- 在窄屏、横屏和放大字体下查看标题、数字、长名称和按钮。弹窗超出高度时仍能滚动到最后一个操作。
- 切换分类后检查展开状态、滚动位置、保存入口和编辑范围。修改单眼后检查另一侧，切换帧后检查基础形象。
- 同时召唤两个角色，分别检查食物、定格和角色设置的归属。侧边栏切换开关时保留窗口，长按换边后旋转屏幕复查位置。
- 检查跟随系统、浅色、深色三种选择，重启后复查首页、编辑器、浮窗和危险操作的对比度。

## 紧凑工具面板

- 首页横幅复用应用图标和 Windows 的 HomeStars 星标。作者下方显示当前安装版本，右侧保留软件操作，统计信息跟随角色列表。
- 悬浮窗的高频操作用 PanelTool、PanelToolGlyph、PanelToolLabel，图标在上，短标签在下，每行四项。点击事件绑定整块，状态随父视图变化。PanelIcon 适合顶栏的设置和关闭按钮，需提供操作名称。
- 角色菜单将长期设置放入两列 PanelSwitch。侧栏「开关」按所选角色保存配置，「快捷」和「更多」只影响当前会话。「临时关闭」中的实色高亮表示该功能暂时停用。尺寸不足时滚动内容区，保留顶栏的拖动、设置和关闭入口。
- 隐藏角色时，其所有分身、食物、定格、边框、碎碎念和控制窗一并隐藏。隐藏的食物不参与觅食，显示时按剩余时长继续过期计时。关闭自动投食保留已有食物，清空或召回时移除。

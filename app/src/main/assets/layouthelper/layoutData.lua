relative = {
  "layout_above", "layout_alignBaseline", "layout_alignBottom", "layout_alignEnd", "layout_alignLeft", "layout_alignParentBottom", "layout_alignParentEnd", "layout_alignParentLeft", "layout_alignParentRight", "layout_alignParentStart", "layout_alignParentTop", "layout_alignRight", "layout_alignStart", "layout_alignTop", "layout_alignWithParentIfMissing", "layout_below", "layout_centerHorizontal", "layout_centerInParent", "layout_centerVertical", "layout_toEndOf", "layout_toLeftOf", "layout_toRightOf", "layout_toStartOf"
}

fds_grid = {
  "添加", "删除", "父控件", "子控件",
  "id", "orientation",
  "columnCount", "rowCount",
  "layout_width", "layout_height", "layout_gravity",
  "onClick", "onLongClick",
  "background", "backgroundColor", "gravity",
  "layout_margin", "layout_marginLeft", "layout_marginTop", "layout_marginRight", "layout_marginBottom",
  "padding", "paddingLeft", "paddingTop", "paddingRight", "paddingBottom",
  "Rotation", "RotationX", "RotationY",
}

fds_linear = {
  "添加", "删除", "父控件", "子控件",
  "id", "orientation", "layout_width", "layout_height", "layout_gravity",
  "onClick", "onLongClick",
  "fitsSystemWindows",
  "background", "backgroundColor", "gravity",
  "layout_margin", "layout_marginLeft", "layout_marginTop", "layout_marginRight", "layout_marginBottom",
  "padding", "paddingLeft", "paddingTop", "paddingRight", "paddingBottom",
  "Rotation", "RotationX", "RotationY",
}

fds_group = {
  "添加", "删除", "父控件", "子控件",
  "id", "layout_width", "layout_height", "layout_gravity",
  "onClick", "onLongClick",
  "fitsSystemWindows",
  "background", "backgroundColor", "gravity",
  "layout_margin", "layout_marginLeft", "layout_marginTop", "layout_marginRight", "layout_marginBottom",
  "padding", "paddingLeft", "paddingTop", "paddingRight", "paddingBottom",
  "Rotation", "RotationX", "RotationY",
  "CardElevation", "radius"
}

fds_text = {
  "删除", "父控件",
  "id", "layout_width", "layout_height", "layout_gravity",
  "onClick", "onLongClick",
  "background", "backgroundColor", "text", "ellipsize",
  "hint", "textColor", "hintTextColor", "textSize", "singleLine", "maxLines", "maxEms", "maxHeight", "maxWidth", "minWidth", "gravity",
  "layout_margin", "layout_marginLeft", "layout_marginTop", "layout_marginRight", "layout_marginBottom",
  "padding", "paddingLeft", "paddingTop", "paddingRight", "paddingBottom",
  "Rotation", "RotationX", "RotationY",
  "CardElevation", "radius"
}

fds_image = {
  "删除", "父控件",
  "id", "layout_width", "layout_height", "layout_gravity",
  "onClick", "onLongClick",
  "background", "backgroundColor", "src", "scaleType", "gravity",
  "layout_margin", "layout_marginLeft", "layout_marginTop", "layout_marginRight", "layout_marginBottom",
  "padding", "paddingLeft", "paddingTop", "paddingRight", "paddingBottom",
  "Rotation", "RotationX", "RotationY", "ColorFilter",
  "CardElevation", "radius"
}

fds_view = {
  "删除", "父控件",
  "id", "layout_width", "layout_height", "layout_gravity",
  "onClick", "onLongClick",
  "fitsSystemWindows",
  "background", "gravity",
  "layout_margin", "layout_marginLeft", "layout_marginTop", "layout_marginRight", "layout_marginBottom",
  "padding", "paddingLeft", "paddingTop", "paddingRight", "paddingBottom",
  "Rotation", "RotationX", "RotationY", "StrokeWidth", "StrokeColor",
  "CardElevation", "radius"
}

-- ===========================================================================
-- 属性中文说明
-- ===========================================================================
-- 布局助手的属性面板是".aly 里能写哪些键"的唯一入口,但键名本身不解释
-- 含义:`layout_gravity` 与 `gravity` 差在哪、`match_parent` 和 `fill` 是
-- 不是一回事、`layout_weight` 只在 LinearLayout 里有效 —— 这些都要翻文档。
--
-- 这里给每个键配一句话说明,面板上以副标题形式显示。查不到说明的键
-- (用户自己写的三方控件属性、或后来新增还没补的)保持原样,不显示副标题,
-- 所以这份表**允许不完整**,不必与上面的 fds_* 表逐项对齐。
--
-- 写法约定:
--   * 用中文,面向"想调个界面但不熟 Android 布局"的用户;
--   * 一句话讲清"这个键控制什么",不抄 API 文档;
--   * 同一含义的键合并描述(如 layout_marginLeft 系列)。
--
-- 键名大小写与 fds_* 里完全一致 —— 面板查表时按原键名匹配,
-- 写成 "rotation" 查不到 "Rotation"。
attrDesc = {
  -- ---- 通用布局尺寸 ----
  id = "控件 ID,布局加载后会成为同名全局变量",
  layout_width = "宽度:match_parent 撑满父容器、wrap_content 按内容、也可写 100dp",
  layout_height = "高度:match_parent 撑满父容器、wrap_content 按内容、也可写 100dp",
  layout_gravity = "自己在父容器里的对齐方式",
  layout_weight = "剩余空间的分配权重(仅 LinearLayout 有效)",
  layout_margin = "四边外边距",
  layout_marginLeft = "左外边距",
  layout_marginTop = "上外边距",
  layout_marginRight = "右外边距",
  layout_marginBottom = "下外边距",

  -- ---- 内边距 ----
  padding = "四边内边距(内容与边框的距离)",
  paddingLeft = "左内边距",
  paddingTop = "上内边距",
  paddingRight = "右内边距",
  paddingBottom = "下内边距",

  -- ---- 容器 ----
  orientation = "子控件的排列方向:vertical 竖排 / horizontal 横排",
  gravity = "自己内部内容的对齐方式(与 layout_gravity 相反)",
  fitsSystemWindows = "内容避开状态栏与导航栏",
  columnCount = "列数(GridLayout)",
  rowCount = "行数(GridLayout)",
  clipToPadding = "子控件是否被裁剪到内边距范围内",

  -- ---- 外观 ----
  background = "背景:可写颜色 #AARRGGBB,也可写图片路径",
  backgroundColor = "背景色,只接受颜色值",
  CardElevation = "卡片阴影高度(仅 MaterialCardView)",
  radius = "卡片圆角半径(仅 MaterialCardView)",
  StrokeWidth = "描边宽度",
  StrokeColor = "描边颜色",
  alpha = "整体透明度:0 全透明 ~ 1 不透明",
  Rotation = "绕中心旋转的角度",
  RotationX = "绕水平轴翻转的角度",
  RotationY = "绕垂直轴翻转的角度",
  elevation = "阴影高度(API 21+)",
  visibility = "可见性:visible 显示 / invisible 占位隐藏 / gone 不占位隐藏",

  -- ---- 文本 ----
  text = "显示的文本内容",
  hint = "输入框为空时的提示文字",
  textColor = "文字颜色",
  hintTextColor = "提示文字颜色",
  textSize = "字号,如 16sp",
  textStyle = "字形:normal / bold / italic / bold|italic",
  singleLine = "是否强制单行(true 时不会换行)",
  maxLines = "最大显示行数",
  maxEms = "单行最多显示几个字符宽(超出省略)",
  maxWidth = "最大宽度",
  maxHeight = "最大高度",
  minWidth = "最小宽度",
  minHeight = "最小高度",
  ellipsize = "文字超长时的省略方式:start / end / middle / marquee",

  -- ---- 图片 ----
  src = "图片路径(相对项目目录,也支持网络地址)",
  scaleType = "图片缩放方式:fitXY 拉伸 / fitCenter 等比居中 / centerCrop 裁切填满 等",
  ColorFilter = "叠加在图片上的颜色滤镜",

  -- ---- 事件 ----
  onClick = "点击回调:可写函数,也可写要调用的全局函数名",
  onLongClick = "长按回调:写法同 onClick",

  -- ---- 输入 ----
  inputType = "输入类型:text 文本 / number 数字 / textPassword 密码 等",
  imeOptions = "软键盘右下角按键:actionDone 完成 / actionSearch 搜索 等",
  password = "是否作为密码框显示(true 时输入内容被打码)",

  -- ---- ConstraintLayout ----
  layout_constraintStart_toStartOf = "本控件左边 对齐 目标控件左边",
  layout_constraintStart_toEndOf = "本控件左边 对齐 目标控件右边",
  layout_constraintEnd_toEndOf = "本控件右边 对齐 目标控件右边",
  layout_constraintEnd_toStartOf = "本控件右边 对齐 目标控件左边",
  layout_constraintTop_toTopOf = "本控件上边 对齐 目标控件上边",
  layout_constraintTop_toBottomOf = "本控件上边 对齐 目标控件下边",
  layout_constraintBottom_toBottomOf = "本控件下边 对齐 目标控件下边",
  layout_constraintBottom_toTopOf = "本控件下边 对齐 目标控件上边",
  layout_constraintLeft_toLeftOf = "同 layout_constraintStart_toStartOf",
  layout_constraintLeft_toRightOf = "同 layout_constraintStart_toEndOf",
  layout_constraintRight_toRightOf = "同 layout_constraintEnd_toEndOf",
  layout_constraintRight_toLeftOf = "同 layout_constraintEnd_toStartOf",

  -- ---- RelativeLayout ----
  layout_above = "放在目标控件的上方",
  layout_below = "放在目标控件的下方",
  layout_toLeftOf = "放在目标控件的左侧",
  layout_toRightOf = "放在目标控件的右侧",
  layout_alignLeft = "左边与目标控件对齐",
  layout_alignRight = "右边与目标控件对齐",
  layout_alignTop = "上边与目标控件对齐",
  layout_alignBottom = "下边与目标控件对齐",
  layout_alignBaseline = "文字基线与目标控件对齐",
  layout_alignParentLeft = "贴父容器左边",
  layout_alignParentRight = "贴父容器右边",
  layout_alignParentTop = "贴父容器顶部",
  layout_alignParentBottom = "贴父容器底部",
  layout_centerInParent = "在父容器中水平垂直都居中",
  layout_centerHorizontal = "在父容器中水平居中",
  layout_centerVertical = "在父容器中垂直居中",

  -- ---- 其它 ----
  tag = "附加标记,可存任意值,代码里用 getTag() 取回",
  minimumWidth = "最小宽度",
  minimumHeight = "最小高度",
  drawingCacheQuality = "绘制缓存质量:auto / low / high(高版本已弃用)",
  importantForAccessibility = "无障碍重要性:auto / yes / no",
  layerType = "图层类型:none / software / hardware",
  textAlignment = "文字对齐方向(API 17+)",
  autoLink = "自动识别链接:web / email / phone / all 等",
  scrollbarStyle = "滚动条样式:insideOverlay / outsideOverlay 等",
  layout_scrollFlags = "AppBarLayout 中的滚动行为:scroll / enterAlways 等",
  layout_collapseMode = "折叠工具栏中的折叠方式:pin 固定 / parallax 视差",
  layout_behavior = "绑定 CoordinatorLayout 行为,如 appbar_scrolling_view_behavior",
  layout_anchor = "以目标控件为锚点定位",
  layout_collapseParallaxMultiplier = "视差系数(0~1)",
}

ns = {
  "Basic Controls",
  "Selection/Switch Controls",
  "List & Pagination Controls",
  "Data Input & Display Controls",
  "Layout Containers",
  "Material Components",
  "Navigation & Action Controls",
  "Progress & Indicators",
  "Special Views",
  "Date & Time Controls"
}

wds = {
  {
    "AppCompatButton",
    "AppCompatEditText",
    "AppCompatTextView",
    "AppCompatImageView",
    "CircleImageView",
    "TextView",
    "EditText",
    "Button",
    "ImageView",
    "Space"
  },
  {
    "AppCompatCheckBox",
    "AppCompatRadioButton",
    "SwitchMaterial",
    "MaterialSwitch",
    "MaterialCheckBox",
    "MaterialRadioButton",
    "CheckBox",
    "RadioButton",
    "Switch"
  },
  {
    "RecyclerView",
    "ListView",
    "ExpandableListView",
    "ViewPager2",
    "AppCompatSpinner",
    "GridView",
    "HorizontalListView",
    "PageView",
    "PageLayout",
    "ExListView",
    "StackView",
    "Spinner"
  },
  {
    "SeekBar",
    "ProgressBar",
    "NumberPicker",
    "AutoCompleteTextView",
    "AppCompatAutoCompleteTextView",
    "AppCompatMultiAutoCompleteTextView",
    "SearchView",
    "TextInputLayout",
    "TextInputEditText",
    "MultiAutoCompleteTextView",
    "TextClock",
    "Chronometer",
    "QuickContactBadge"
  },
  {
    "LinearLayout",
    "FrameLayout",
    "RelativeLayout",
    "ConstraintLayout",
    "CoordinatorLayout",
    "CardView",
    "GridLayout",
    "ScrollView",
    "HorizontalScrollView",
    "NestedScrollView",
    "TableLayout",
    "TableRow",
    "SwipeRefreshLayout",
    "SlidingPaneLayout",
    "ViewAnimator",
    "ViewFlipper",
    "ViewSwitcher"
  },
  {
    "AppBarLayout",
    "BottomAppBar",
    "BottomNavigationView",
    "Chip",
    "ChipGroup",
    "FloatingActionButton",
    "ExtendedFloatingActionButton",
    "TabLayout",
    "MaterialCardView",
    "Slider",
    "MaterialDivider",
    "CollapsingToolbarLayout",
    "MaterialToolbar",
    "MaterialButton",
    "MaterialTextView",
    "MaterialTextField",
    "RangeSlider"
  },
  {
    "Toolbar",
    "SearchBar",
    "NavigationView",
    "TabHost",
    "TabWidget",
    "ZoomButton",
    "ZoomControls"
  },
  {
    "LinearProgressIndicator",
    "CircularProgressIndicator",
    "LoadingIndicator"
  },
  {
    "VideoView",
    "WebView",
    "MarkdownView",
    "AnalogClock",
    "PullingLayout"
  },
  {
    "DatePicker",
    "TimePicker",
    "CalendarView"
  }
}

ns2 = {
  "基础控件",
  "选择/开关控件",
  "列表与分页控件",
  "数据输入与展示控件",
  "布局容器",
  "Material 组件",
  "导航与操作控件",
  "进度与指示器",
  "特殊视图",
  "日期与时间控件"
}

wds2 = {
  {
    "兼容包按钮",
    "兼容包编辑文本",
    "兼容包文本视图",
    "兼容包图片视图",
    "圆形图片视图",
    "文本视图",
    "编辑文本",
    "按钮",
    "图片视图",
    "空白占位视图"
  },
  {
    "兼容包复选框",
    "兼容包单选按钮",
    "Material 开关",
    "Material 开关",
    "Material 复选框",
    "Material 单选按钮",
    "复选框",
    "单选按钮",
    "开关"
  },
  {
    "循环视图",
    "列表视图",
    "可展开列表视图",
    "视图分页器2",
    "兼容包下拉列表",
    "网格视图",
    "水平列表视图",
    "页面视图",
    "页面布局",
    "可扩展列表视图",
    "栈视图",
    "下拉列表"
  },
  {
    "拖动条",
    "进度条",
    "数字选择器",
    "自动完成文本视图",
    "兼容包自动完成文本视图",
    "兼容包多自动完成文本视图",
    "搜索视图",
    "文本输入布局",
    "文本输入编辑文本",
    "多自动完成文本视图",
    "文本时钟",
    "计时器",
    "快速联系人徽章"
  },
  {
    "线性布局",
    "帧布局",
    "相对布局",
    "约束布局",
    "协调布局",
    "卡片视图",
    "网格布局",
    "滚动视图",
    "水平滚动视图",
    "嵌套滚动视图",
    "表格布局",
    "表格行",
    "下拉刷新布局",
    "滑动面板布局",
    "视图动画器",
    "视图翻转器",
    "视图切换器"
  },
  {
    "应用栏布局",
    "底部应用栏",
    "底部导航视图",
    "芯片",
    "芯片组",
    "悬浮操作按钮",
    "扩展悬浮操作按钮",
    "标签布局",
    "Material 卡片视图",
    "滑块",
    "Material 分割线",
    "折叠工具栏布局",
    "Material 工具栏",
    "Material 按钮",
    "Material 文本视图",
    "Material 文本输入框",
    "范围滑块"
  },
  {
    "工具栏",
    "搜索栏",
    "导航视图",
    "标签宿主",
    "标签组件",
    "缩放按钮",
    "缩放控件"
  },
  {
    "线性进度指示器",
    "圆形进度指示器",
    "加载指示器"
  },
  {
    "视频视图",
    "网页视图",
    "Markdown 预览",
    "模拟时钟",
    "下拉布局"
  },
  {
    "日期选择器",
    "时间选择器",
    "日历视图"
  }
}

CAN_HAVE_CHILDREN = {
  LinearLayoutCompat,
  Toolbar,
  MaterialCardView,
  TextInputLayout,
  ChipGroup,
  TabLayout,
  AppBarLayout,
  CollapsingToolbarLayout,
  ConstraintLayout,
  CoordinatorLayout,
  DrawerLayout,
  GridLayout,
  SwipeRefreshLayout,
  SlidingPaneLayout,
  ViewPager2,
  NestedScrollView,
  MaterialButtonToggleGroup,
  BottomAppBar,
  CardView,
  FrameLayout,
  GridLayout,
  LinearLayout,
  RelativeLayout,
  TableLayout,
  TableRow,
  ViewAnimator,
  ViewFlipper,
  ViewSwitcher,
  HorizontalScrollView,
  ScrollView,
  ListView,
  GridView,
  ExpandableListView,
  RadioGroup,
  TabHost,
  PullingLayout,
  PageLayout,
}

TEXTVIEW_COMPAT = {
  AppCompatTextView,
  MaterialTextView,
  AppCompatEditText,
  TextInputEditText,
  AppCompatAutoCompleteTextView,
  AppCompatMultiAutoCompleteTextView,
  AppCompatButton,
  MaterialButton,
  MaterialRadioButton,
  MaterialCheckBox,
  AppCompatCheckBox,
  AppCompatRadioButton,
  SwitchMaterial,
  MaterialSwitch,
  Chronometer,
  TextClock,
  EditText,
  AutoCompleteTextView,
  MultiAutoCompleteTextView,
  TextView,
  Button,
  RadioButton,
  CheckBox,
  Switch,
}

IMAGEVIEW_COMPAT = {
  AppCompatImageView,
  ImageView,
  CircleImageView,
  QuickContactBadge,
}

LINEARLAYOUT_COMPAT = {
  LinearLayout,
  LinearLayoutCompat,
  RadioGroup,
  TabHost,
  AppBarLayout,
  MaterialButtonToggleGroup,
  BottomAppBar,
  BottomNavigationView,
  ChipGroup,
}

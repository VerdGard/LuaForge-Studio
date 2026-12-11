-- 布局助手的公共基础模块:尺寸换算 / 主题取色 / 日志落盘 / 边到边布局。
--
-- ## 为什么需要这个文件
--
-- 1.7.0 移除了全局工具类 `UiUtil` / `ThemeUtil`(以及随之注册的 `dp2px` /
-- `actionBarSize`),而布局助手的脚本仍在调用它们,结果是打开助手直接崩在
-- `attempt to call a nil value (global 'actionBarSize')`。
--
-- 依赖宿主注入的全局函数本来就不该是这类工具脚本的前提:它们跑在自己的
-- Lua 环境里,换个宿主就失效。所以这里全部自行实现,只依赖 `activity`。
--
-- 1.7.1 进一步把**重复代码**收进来:原先 `main.lua` 与 `loadlayout2.lua`
-- 各自抄了一份"解析日志路径 + 追加一行"的逻辑(约 20 行 × 2),两处的
-- 时间格式、标签拼法都要手工保持一致,改一处忘另一处就会出现同一份日志里
-- 两种格式。现在只有这里的 `log()` 一个出口。
--
-- 本模块被 `main.lua`、`layouthelper.lua`、`method.lua`、`MyBottomSheetDialog.lua`
-- 以及 `loadlayout2.lua` 共用,**不依赖任何全局变量**(除 `activity`)。

local _M = {}

local bindClass = luajava.bindClass
local BuildVersion = bindClass "android.os.Build$VERSION"

--- 取当前屏幕的 DisplayMetrics。
-- 优先用 activity,取不到时退回 Resources(布局助手始终运行在 Activity 里)。
local function metrics()
  local ok, dm = pcall(function()
    return activity.getResources().getDisplayMetrics()
  end)
  if ok and dm ~= nil then return dm end
  error("luadiv: 无法获取 DisplayMetrics(缺少 activity)")
end

-- ---------------------------------------------------------------------------
-- 尺寸换算
-- ---------------------------------------------------------------------------

--- dp → px,四舍五入到整像素。
-- 用 floor(x + 0.5) 而不是 math.floor(x):后者对 1.9999 这类浮点误差会少 1px,
-- 在描边宽度上会直接表现为"有的边有线、有的边没有"。
-- @param v number dp 值
-- @return integer px
function _M.dp2px(v)
  local density = metrics().density
  return math.floor(tonumber(v) * density + 0.5)
end

--- sp → px。文本尺寸用这个;与 dp 的区别只在字体缩放。
function _M.sp2px(v)
  local dm = metrics()
  return math.floor(tonumber(v) * dm.scaledDensity + 0.5)
end

--- 屏幕宽度(px)。
function _M.screenWidth()
  return metrics().widthPixels
end

--- 屏幕高度(px)。
function _M.screenHeight()
  return metrics().heightPixels
end

--- ActionBar 的标准高度(px)。
--
-- Android 没有公开的"读 ActionBar 高度"API,但主题属性 `?attr/actionBarSize`
-- 是稳定约定;这里优先解主题属性,解不出来时按 Material 规范退回 56dp ——
-- 布局助手只是个编辑工具,差几个像素不影响使用,不值得为它引入更多依赖。
--
-- 注意 `actionBarSize` 是**框架**属性(android.R.attr),用
-- `getIdentifier(name, "attr", "android")` 查;查不到(个别 ROM 裁剪)才走兜底。
function _M.actionBarSize()
  local ok, px = pcall(function()
    local TypedValue = bindClass("android.util.TypedValue")
    local tv = TypedValue()
    local res = activity.getResources()
    local id = res.getIdentifier("actionBarSize", "attr", "android")
    if id == 0 then return nil end
    if not activity.getTheme().resolveAttribute(id, tv, true) then return nil end
    return TypedValue.complexToDimensionPixelSize(tv.data, res.getDisplayMetrics())
  end)
  if ok and px and px > 0 then return px end
  return _M.dp2px(56)
end

-- ---------------------------------------------------------------------------
-- 主题取色
-- ---------------------------------------------------------------------------

--- 读主题属性对应的颜色。
--
-- 为什么不用 `MaterialColors.getColor(view, attr)`:
-- 它的重载在不同 material 版本间不一致,luajava 按参数类型匹配很容易踩到
-- "no matching method",而这里只需要一个整型色值。
--
-- @param name string 属性名,如 "colorPrimary"、"colorBackground"
-- @param fallback number 解析失败时的返回值
-- @return number ARGB 色值
function _M.themeColor(name, fallback)
  local ok, color = pcall(function()
    local res = activity.getResources()
    -- 先查本应用(material 的属性由依赖合并进来),再查框架
    local id = res.getIdentifier(name, "attr", activity.getPackageName())
    if id == 0 then id = res.getIdentifier(name, "attr", "android") end
    if id == 0 then return nil end

    local TypedValue = bindClass("android.util.TypedValue")
    local tv = TypedValue()
    if not activity.getTheme().resolveAttribute(id, tv, true) then return nil end
    -- 颜色型直接取值
    if tv.type >= TypedValue.TYPE_FIRST_COLOR_INT and tv.type <= TypedValue.TYPE_LAST_COLOR_INT then
      return tv.data
    end
    -- 引用型(指向另一个 color 资源)再解一层
    if tv.resourceId ~= 0 then
      return res.getColor(tv.resourceId, activity.getTheme())
    end
    return nil
  end)
  if ok and type(color) == "number" then return color end
  return fallback
end

--- 当前主题是不是浅色(按 colorBackground 的亮度判断)。
--
-- 用途:状态栏图标颜色必须与背景对比 —— 浅色背景要深色图标
-- (SYSTEM_UI_FLAG_LIGHT_STATUS_BAR),深色背景则相反。写死任何一边都会
-- 在另一种主题下变成"看不见的图标"。
function _M.isLightTheme()
  local bg = _M.themeColor("colorBackground", 0xFFFFFFFF)
  -- 相对亮度近似(ITU-R BT.601):够用来判断"浅色/深色",不必上精确公式
  local r = math.floor(bg / 0x10000) % 0x100
  local g = math.floor(bg / 0x100) % 0x100
  local b = bg % 0x100
  return (r * 299 + g * 587 + b * 114) / 1000 > 128
end

--- 让窗口按"边到边"方式布局(内容延伸到状态栏/导航栏之下)。
--
-- 原先由全局工具 `UiUtil.applyEdgeToEdgePreference` 提供,1.7.0 移除该类后
-- `MyBottomSheetDialog.lua` 调用它会直接崩(`attempt to call a nil value`)。
-- 这里用系统 API 复现同样的效果:
--
-- - API 30+ 用 `Window.setDecorFitsSystemWindows(false)`,这是官方推荐做法;
-- - 低版本回退到 layout 系三个 `SYSTEM_UI_FLAG`,只改这三位、保留其它标志,
--   否则会把状态栏可见性一并覆盖掉。
--
-- @param window  android.view.Window
-- @param enabled true = 边到边;false = 恢复系统默认(为系统栏留出空间)
function _M.applyEdgeToEdgePreference(window, enabled)
  if window == nil then return end
  pcall(function()
    if BuildVersion.SDK_INT >= 30 then
      window.setDecorFitsSystemWindows(not enabled)
      return
    end

    local LAYOUT_STABLE = 0x0100
    local LAYOUT_HIDE_NAVIGATION = 0x0200
    local LAYOUT_FULLSCREEN = 0x0400
    local mask = LAYOUT_STABLE | LAYOUT_HIDE_NAVIGATION | LAYOUT_FULLSCREEN

    local view = window.getDecorView()
    local current = view.getSystemUiVisibility()
    -- 先清掉这三位,再按需置位
    local cleared = current & ~mask
    if enabled then
      cleared = cleared | mask
    end
    view.setSystemUiVisibility(cleared)
  end)
end

--- 按当前主题设置状态栏图标明暗,并(可选)隐藏导航栏。
--
-- 原实现无条件写 `LIGHT_STATUS_BAR | HIDE_NAVIGATION`:深色主题下状态栏图标
-- 是浅色的,再加 LIGHT_STATUS_BAR 就变成"浅色图标 + 深色背景"……反过来,
-- 浅色主题下不加则看不见。HIDE_NAVIGATION 更是把三键导航整个藏掉,
-- 用户只能靠手势返回 —— 编辑工具不该有这种行为。
--
-- @param window android.view.Window
function _M.applyStatusBarAppearance(window)
  if window == nil then return end
  pcall(function()
    local view = window.getDecorView()
    local flags = view.getSystemUiVisibility()
    local LIGHT_STATUS_BAR = 0x2000
    if _M.isLightTheme() then
      flags = flags | LIGHT_STATUS_BAR
    else
      flags = flags & ~LIGHT_STATUS_BAR
    end
    view.setSystemUiVisibility(flags)
  end)
end

-- ---------------------------------------------------------------------------
-- 日志
-- ---------------------------------------------------------------------------

local logPathCache

--- 运行时日志文件路径。
--
-- 询问 core 的 `LfPaths`:它按"外部目录是否可写"在
-- `<容器根>/logs/luaforge.log` 与 `filesDir/logs/luaforge.log` 之间选择,
-- 与 IDE 埋点、core 运行时写的是**同一个文件**。
-- 类不存在(脚本被拷到别的运行时)时才退回约定的默认路径。
function _M.logFile()
  if logPathCache then return logPathCache end
  local ok, paths = pcall(function()
    return bindClass("com.luaforge.studio.utils.LfPaths")
  end)
  if ok and paths ~= nil then
    local ok2, p = pcall(function() return paths.logFile(activity) end)
    if ok2 and type(p) == "string" and p ~= "" then
      logPathCache = p
      return p
    end
  end
  logPathCache = "/storage/emulated/0/LuaForge-Studio/logs/luaforge.log"
  return logPathCache
end

--- 追加一行运行时日志。标签由本函数补,**调用方只传正文**。
--
-- 双前缀问题:早期每个调用点自己拼 "[Layouthelper]",再加上这里又拼一次,
-- 日志里出现 "[Layouthelper] [Layouthelper] ...",按标签过滤时翻倍。
--
-- @param level string "INFO" / "WARN" / "ERROR"
-- @param msg any 正文(自动 tostring)
-- @param tag string|nil 标签,默认 "Layouthelper"
function _M.log(level, msg, tag)
  -- 落盘失败绝不能让助手崩掉:日志是诊断手段,不是功能
  pcall(function()
    local file = io.open(_M.logFile(), "a+")
    if not file then return end
    file:write(string.format("[%s] [%s] [%s] %s\n",
      os.date("%Y-%m-%d %H:%M:%S"), tostring(level), tostring(tag or "Layouthelper"),
      tostring(msg)))
    file:close()
  end)
end

function _M.info(msg, tag) _M.log("INFO", msg, tag) end
function _M.warn(msg, tag) _M.log("WARN", msg, tag) end
function _M.error(msg, tag) _M.log("ERROR", msg, tag) end

return _M

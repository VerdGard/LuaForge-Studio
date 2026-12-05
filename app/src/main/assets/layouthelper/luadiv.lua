-- 尺寸/主题尺寸换算(布局助手内共用的最小实现)
--
-- ## 为什么需要这个文件
--
-- 1.7.0 移除了全局工具类 `UiUtil` / `ThemeUtil`,顺带把注册到 Lua 全局表的
-- `dp2px` / `actionBarSize` 一起去掉了。而布局助手的三处脚本仍在调用它们:
--
--   layouthelper.lua : actionBarSize() + dp2px(8)   -- 工具栏高度
--   method.lua       : dp2px(1) / dp2px(4) / dp2px(5) -- 描边宽度
--
-- 结果就是打开「布局助手」直接崩在 `attempt to call a nil value (global
-- 'actionBarSize')`,连布局都没加载出来。
--
-- 依赖全局函数本来也不该是这类工具脚本的前提:它们跑在自己的 Lua 环境里,
-- 换个宿主就失效。因此这里用 `displayMetrics` 自行换算,不再依赖任何全局函数。

local _M = {}

-- 与其它脚本一致:直接用 luajava.bindClass,不依赖宿主注入的全局 bindClass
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

--- dp → px,四舍五入到整像素。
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
function _M.actionBarSize()
  local ok, px = pcall(function()
    local TypedValue = bindClass("android.util.TypedValue")
    local tv = TypedValue()
    -- android.R.attr.actionBarSize 需要通过 R 类取 id;用 bindClass 拿不到静态
    -- 内部类字段,这里直接查资源名,避免硬编码 number
    local res = activity.getResources()
    local id = res.getIdentifier("actionBarSize", "attr", "android")
    if id == 0 then return nil end
    if not activity.getTheme().resolveAttribute(id, tv, true) then return nil end
    return TypedValue.complexToDimensionPixelSize(
      tv.data, res.getDisplayMetrics())
  end)
  if ok and px and px > 0 then return px end
  return _M.dp2px(56)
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

return _M

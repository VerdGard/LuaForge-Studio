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

return _M

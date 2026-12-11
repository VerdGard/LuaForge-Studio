-- 布局助手的渲染/序列化工具。
--
-- ## 职责
--
-- - `showlayout(layout)`   把渲染好的根控件挂到助手界面(替换旧内容)
-- - `dumplayout(t)`        把布局表序列化回 `.aly` 文本(保存时用)
-- - `onTouch(v, e)`        控件的点选/拖动处理(由 loadlayout2 挂到每个 View 上)
-- - `getCurr(v)`           把某个 View 设为"当前选中",并按类型刷新属性面板
-- - `adapter(id, list)`    给 ListView 塞字符串列表
-- - 默认/选中态的描边 drawable
--
-- ## 1.7.1 的修正
--
-- - **`dumplayout` 不再把函数值写成非法文本**:布局表里可以有函数(比如
--   `{ function(v) return ListView(v) end }` 这种"工厂节点"),原实现遇到
--   函数走 `tostring(v)` 分支,输出 `function: 0x7f...` —— 存回去之后
--   `.aly` 直接语法错误,用户下次打开就废了。现在这类值被显式跳过。
-- - **属性输出顺序稳定**:`pairs` 的遍历顺序不确定,同一份布局每次保存都会
--   得到不同的属性排列,git diff 全是噪点。改为按键名排序输出。
-- - **删掉从未被调用的 `getAbs` / `toWH` / `to`**:它们是移植时的残留,
--   其中 `toWH` 依赖的 `tointeger` 还是本项目 Lua 方言自带函数,标准
--   Lua 里没有 —— 留着只会误导后来的人以为可用。

local bindClass = luajava.bindClass
local MotionEvent = bindClass "android.view.MotionEvent"
local GradientDrawable = bindClass "android.graphics.drawable.GradientDrawable"
local ArrayListAdapter = bindClass "android.widget.ArrayListAdapter"
local String = bindClass "java.lang.String"
local Colors = require "Colors"
local Luadiv = require "luadiv"

local _M = {}

-- ---------------------------------------------------------------------------
-- 渲染
-- ---------------------------------------------------------------------------

function _M.showlayout(layout)
  root.removeAllViews()
  root.addView(layout)
  return _M
end

-- ---------------------------------------------------------------------------
-- 序列化
-- ---------------------------------------------------------------------------

--- 判断一个值能否安全地写成 `.aly` 文本。
-- 函数 / userdata(类或其他 Java 对象)/ 线程都写不出合法 Lua 字面量。
local function isSerializable(v)
  local t = type(v)
  return t == "nil" or t == "boolean" or t == "number" or t == "string" or t == "table"
end

--- 把一个字符串值写成 Lua 字面量。
-- 含引号或换行的用长括号 `[==[ ... ]==]`,避免转义地狱。
local function quote(s)
  if s:find("[\"\'\r\n]") then
    return "[==[" .. s .. "]==]"
  end
  return "\"" .. s .. "\""
end

--- 把布局表序列化为 `.aly` 文本。
--
-- @param t table 布局表
-- @param indent string|nil 当前缩进
-- @param isRoot boolean|nil 是否根节点(根不缩进)
-- @return string
function _M.dumplayout(t, indent, isRoot)
  indent = indent or ""
  local nextIndent = indent .. "  "
  local currentIndent = isRoot and "" or indent
  local out = { currentIndent .. "{\n" }

  -- 第一个元素:控件类 / 嵌套表 / 其它标量
  local head = t[1]
  -- 类对象有两种形态:luajava 的 userdata,以及 Lua 侧类系统(见
  -- debugger.lua 的 SimpleClass)的 table。两者都靠 `getSimpleName` 取名,
  -- 所以按"有没有这个方法"判断,比只认 userdata 更稳。
  local isClassLike = head ~= nil and (type(head) == "userdata"
    or (type(head) == "table" and type(head.getSimpleName) == "function"))

  if isClassLike then
    local ok, name = pcall(function() return head.getSimpleName() end)
    out[#out + 1] = nextIndent .. tostring(ok and name or "Object") .. ";\n"
  elseif type(head) == "string" then
    out[#out + 1] = nextIndent .. quote(head) .. ",\n"
  elseif type(head) == "table" then
    out[#out + 1] = _M.dumplayout(head, nextIndent, false)
  elseif head ~= nil then
    if isSerializable(head) then
      out[#out + 1] = nextIndent .. tostring(head) .. ",\n"
    end
    -- 函数等不可序列化的头元素:跳过,不留半截语法
  end

  -- 键值对。排序输出:同一张表每次保存得到同样文本,git diff 才有意义。
  local keys = {}
  for k in pairs(t) do
    if type(k) == "string" then keys[#keys + 1] = k end
  end
  table.sort(keys)

  for _, k in ipairs(keys) do
    local v = t[k]
    if type(v) == "table" then
      out[#out + 1] = nextIndent .. k .. " = " .. _M.dumplayout(v, nextIndent, false)
    elseif type(v) == "string" then
      out[#out + 1] = nextIndent .. k .. " = " .. quote(v) .. ";\n"
    elseif isSerializable(v) then
      out[#out + 1] = nextIndent .. k .. " = " .. tostring(v) .. ";\n"
    end
    -- 函数 / userdata 属性:`.aly` 里写不出来,直接略过
  end

  -- 数组部分(跳过第一个元素)
  for i = 2, #t do
    local v = t[i]
    if type(v) == "table" then
      out[#out + 1] = _M.dumplayout(v, nextIndent, false)
    elseif type(v) == "string" then
      out[#out + 1] = nextIndent .. quote(v) .. ",\n"
    elseif isSerializable(v) then
      out[#out + 1] = nextIndent .. tostring(v) .. ",\n"
    end
  end

  out[#out + 1] = currentIndent .. "};\n"
  return table.concat(out)
end

-- ---------------------------------------------------------------------------
-- 选中态外观
-- ---------------------------------------------------------------------------

--- 常态描边:1dp 的 colorOutline。
function _M.getDefaultLayoutDrawable()
  return GradientDrawable()
    .setStroke(Luadiv.dp2px(1), Colors.colorOutline, Luadiv.dp2px(4), Luadiv.dp2px(5))
    .setGradientRadius(700)
    .setGradientType(1)
end

--- 选中态描边:1dp 的 colorPrimary。
local function getSelectLayoutDrawable()
  return GradientDrawable()
    .setStroke(Luadiv.dp2px(1), Colors.colorPrimary, 0, 0)
    .setGradientRadius(700)
    .setGradientType(1)
end

-- ---------------------------------------------------------------------------
-- 属性面板
-- ---------------------------------------------------------------------------

--- 属性行文本;API 28+ 用 Spannable 把"值"部分染成主题色,旧版本退回纯文本。
--
-- 为什么按版本分支:`SpannableString` 对 UTF-8 下标的要求在 28 之前不同,
-- 中文键名会错位染色。
local function getSpannableString(key, str)
  local text = key .. " = " .. tostring(str)
  if bindClass("android.os.Build").VERSION.SDK_INT < 28 then
    return text
  end
  local ok, spannable = pcall(function()
    local SpannableString = bindClass "android.text.SpannableString"
    local ForegroundColorSpan = bindClass "android.text.style.ForegroundColorSpan"
    local Spanned = bindClass "android.text.Spanned"
    local s = SpannableString(text)
    s.setSpan(
      ForegroundColorSpan(Colors.colorPrimary),
      utf8.len(key .. " = "),
      utf8.len(text),
      Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    return s
  end)
  return ok and spannable or text
end

local function isView(v, list)
  for _, cls in ipairs(list) do
    if luajava.instanceof(v, cls) then
      return true
    end
  end
  return false
end

--- 判断 v 是不是某个类的实例;类缺失(未在 classes.lua 里绑定)时返回 false。
--
-- 不能直接写 `luajava.instanceof(v, SomeClass)`:`SomeClass` 是全局变量,
-- 未绑定时是 nil,而 luajava 的 instanceof 第二个参数要求是 Class,
-- 传 nil 会抛 ClassCastException —— 一个"没绑定"变成"整个面板刷不出来"。
local function isInstance(v, class)
  if class == nil or v == nil then return false end
  local ok, result = pcall(luajava.instanceof, v, class)
  return ok and result
end

--- 给 ListView 塞字符串列表(每次替换适配器,避免旧数据残留)。
--
-- `String(list)` 不是"转字符串":luajava 用 `String` 类对象接收表参数时会
-- 构造 `String[]` 数组,正好匹配 `ArrayListAdapter(Context, T[])` 这个重载。
-- 第一个参数 `activity` 不能省 —— 少了它就没有 Context,适配器建不出来。
function _M.adapter(id, list)
  id.setAdapter(ArrayListAdapter(activity, String(list)))
end

--- 把某个 View 设为当前选中,并按控件类型刷新属性面板内容。
--
-- 面板内容 = 该类型的"常用属性模板" + 该控件实际已有的属性
-- + 表格里其它未登记属性。已有值的行前面带 `key = value`(主题色高亮),
-- 方便一眼看出哪些属性设过。
function getCurr(v)
  curr = v.Tag
  currView = v
  fd_title.setText(tostring(v.Class.getSimpleName()))

  if isInstance(v, GridLayout) then
    _M.adapter(fd_list, fds_grid)
  elseif isView(v, LINEARLAYOUT_COMPAT) then
    _M.adapter(fd_list, fds_linear)
  elseif isView(v, CAN_HAVE_CHILDREN) then
    _M.adapter(fd_list, fds_group)
  elseif isView(v, TEXTVIEW_COMPAT) then
    _M.adapter(fd_list, fds_text)
  elseif isView(v, IMAGEVIEW_COMPAT) then
    _M.adapter(fd_list, fds_image)
  else
    _M.adapter(fd_list, fds_view)
  end

  -- 父容器类型决定的额外属性
  local adapter = fd_list.getAdapter()
  local parent = v.Parent
  if isInstance(parent, LinearLayout) then
    adapter.add("layout_weight")
  elseif isInstance(parent, AbsoluteLayout) then
    adapter.insert(5, "layout_x")
    adapter.insert(6, "layout_y")
  elseif isInstance(parent, RelativeLayout) then
    for _, name in ipairs(relative) do
      adapter.add(name)
    end
  end

  -- 把"已设过的属性"与"模板里还没列的属性"合并进面板。
  --
  -- `table.clone` 是本项目 Lua 方言的深拷贝;这里只需要浅拷贝 + 过滤数字键,
  -- 用标准写法即可,不必依赖方言。
  local unknowns = {}
  for k, val in pairs(curr) do
    if not tonumber(k) then
      unknowns[k] = val
    end
  end

  -- 已设过的属性:从模板里摘掉,再插到 `id` 那一行的位置(便于对照)
  local insertAt = 4
  for idx = adapter.getCount() - 1, 0, -1 do
    local key = adapter.getItem(idx)
    if key == "id" then insertAt = idx end
    if curr[key] ~= nil then
      adapter.remove(idx)
      adapter.insert(insertAt, getSpannableString(key, curr[key]))
      unknowns[key] = nil
    end
  end

  -- 剩下的自动登记(排序后插入,否则面板顺序每次都不一样)
  local extraKeys = {}
  for k in pairs(unknowns) do extraKeys[#extraKeys + 1] = tostring(k) end
  table.sort(extraKeys)
  for _, k in ipairs(extraKeys) do
    adapter.insert(insertAt, getSpannableString(k, unknowns[k]))
  end

  fd_dlg.show()
end

-- ---------------------------------------------------------------------------
-- 点选
-- ---------------------------------------------------------------------------

local lastX, lastY = 0, 0

--- 点选/拖动处理:按下高亮,抬起时若位移很小则视为点击。
--
-- 判据 `(dx)^2 < 100` 与原版一致:容许十几像素的抖动,超过就当成拖动、
-- 不弹面板 —— 否则用户滑动查看长布局时会被属性面板不断打断。
--
-- @return boolean true 表示已消费事件
function _M.onTouch(v, e)
  curr = v.Tag
  currView = v

  local action = e.getAction()
  if action == MotionEvent.ACTION_DOWN then
    v.setForeground(getSelectLayoutDrawable())
    lastX = e.getRawX()
    lastY = e.getRawY()
    return true
  end

  if action == MotionEvent.ACTION_UP then
    v.setForeground(_M.getDefaultLayoutDrawable())
    local dx = e.getRawX() - lastX
    local dy = e.getRawY() - lastY
    if dx * dx < 100 and dy * dy < 100 then
      getCurr(v)
    end
    return true
  end

  -- 其它动作(MOVE/CANCEL)也消费,否则滑动会穿透到用户布局自身的手势
  return true
end

return _M

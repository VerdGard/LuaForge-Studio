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
  -- 未设置值的属性只显示键名。早先无说明的分支会把 nil 直接拼成
  -- `key = nil`,面板上看着像"这个属性被设成了 nil"。
  if str == nil then
    return tostring(key)
  end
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

--- 取该属性的中文说明;没有登记就返回 nil(面板上不显示副标题)。
--
-- `attrDesc` 定义在 `layoutData.lua`。查不到是正常情况 —— 三方控件自定义属性、
-- 或新加进模板但还没补说明的键,都不该影响面板显示。
local function attrDescription(key)
  local desc = rawget(_G, "attrDesc")
  if type(desc) ~= "table" then return nil end
  local d = desc[key]
  if type(d) ~= "string" or #d == 0 then return nil end
  return d
end

--- 生成一行属性文本:`key = value` 第一行,中文说明作为第二行的小字。
--
-- ## 为什么要带说明
--
-- 属性面板是"`.aly` 里能写哪些键"的唯一入口,但键名本身不解释含义:
-- `layout_gravity` 和 `gravity` 差在哪、`layout_weight` 只在 LinearLayout 有效、
-- `match_parent` 与 `fill` 是否等价 —— 不查文档根本看不出来。
-- 把一句话说明挂在行下,用户不必离开预览界面。
--
-- ## 为什么要一次性在纯文本上套 Span
--
-- 早期写法是先 `getSpannableString(key, value)` 得到带值染色的 Spannable,
-- 再用 `tostring(head) .. "\n" .. desc` 拼上说明。两个问题:
--
--   1. `head` 是 Java 对象,`tostring()` 出来是 `android.text.SpannableString@1f2a3b`
--      这种地址串 —— 说明文字被粘在一串垃圾后面;
--   2. 拼出来的虽然还是字符串,但**值的染色区间**已经失效,因为外层又包了一层。
--
-- 现在改成:先在纯文本上把整行拼好(`key = value\n说明`),再对已知的两段
-- 区间分别套 Span。区间由 `#key` 与 `#desc` 直接算出,不依赖中间对象的字符串形态。
--
-- @param key string 属性名
-- @param value any|nil 当前值;nil 表示该属性尚未设置
local function formatAttributeRow(key, value)
  local keyText = tostring(key)
  local headText = value == nil and keyText or (keyText .. " = " .. tostring(value))
  local desc = attrDescription(key)

  -- 无说明:只显示 `key` 或 `key = value`
  if desc == nil then
    return getSpannableString(keyText, value)
  end

  local text = headText .. "\n" .. desc

  -- 旧版本没有稳定的 UTF-8 下标 Span 支持,退回两行纯文本
  if bindClass("android.os.Build").VERSION.SDK_INT < 28 then
    return text
  end

  local ok, spannable = pcall(function()
    local SpannableString = bindClass "android.text.SpannableString"
    local ForegroundColorSpan = bindClass "android.text.style.ForegroundColorSpan"
    local RelativeSizeSpan = bindClass "android.text.style.RelativeSizeSpan"
    local Spanned = bindClass "android.text.Spanned"

    local s = SpannableString(text)

    -- 第一段:`key` 之后的值部分(仅当有值)染主题色
    if value ~= nil then
      local valueStart = utf8.len(keyText .. " = ")
      s.setSpan(
        ForegroundColorSpan(Colors.colorPrimary),
        valueStart,
        utf8.len(headText),
        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    end

    -- 第二段:说明整段缩小并降亮度
    local descStart = utf8.len(headText) + 1      -- 跳过换行符
    local descEnd = utf8.len(text)
    s.setSpan(RelativeSizeSpan(0.82), descStart, descEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    s.setSpan(
      ForegroundColorSpan(Luadiv.themeColor("colorOnSurfaceVariant", 0xFF888888)),
      descStart, descEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    return s
  end)
  return ok and spannable or text
end

--- 单行格式化(导出供测试与外部复用)。
_M.formatAttributeRow = formatAttributeRow

--- 把纯键名列表转成带中文说明的显示列表(不修改入参)。
function _M.formatAttrList(list)
  local out = {}
  for i = 1, #list do
    out[i] = formatAttributeRow(list[i], nil)
  end
  return out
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

--- 给 ListView 塞一行行文本(每次替换适配器,避免旧数据残留)。
--
-- ## 为什么不再用 `String(list)`
--
-- 早先写法是 `ArrayListAdapter(activity, String(list))`,依赖 luajava 把表
-- 转成 `String[]` 并匹配 `ArrayListAdapter(Context, T[])` 重载。那时列表里
-- 全是纯 Lua 字符串,所以没问题。
--
-- 属性行改成带说明的两行文本后,元素是 `SpannableString` **Java 对象**。
-- 强转成 `String[]` 会让每个元素走一次 `toString()`,得到
-- `android.text.SpannableString@1f2a3b` 这种地址串;某些实现下还会因
-- 无法转换而抛异常 —— 异常一抛,`getCurr` 整体中断,**属性面板整个空白**。
--
-- 现在先建空适配器,再逐项 `add`。`ArrayListAdapter.add(T)` 接收 Object,
-- 原样保留元素类型;`getView` 里对 `CharSequence` 走 `setText(CharSequence)`,
-- 因此 Span 生效。
--
-- 第一个参数 `activity` 不能省 —— 少了它就没有 Context,适配器建不出来。
function _M.adapter(id, list)
  -- 建空适配器再逐项 add,不引入任何新绑定的类。
  --
  -- 这里**不能**用 `ArrayList()`:layouthelper 的 `classes.lua` 是显式白名单,
  -- 只绑定它列出的那些控件类,不像 `import.lua` 那样给 `java.util.` 自动补前缀。
  -- 写过 `local items = ArrayList()` 会得到 "attempt to call a nil value
  -- (global 'ArrayList')" —— 在 onTouch 里抛,整个属性面板刷不出来。
  --
  -- `ArrayListAdapter(Context)` 走 `simple_list_item_1`,内部自带一个
  -- `ArrayList`,正好用来逐项填。类本身在本文件顶部 `bindClass` 绑定过。
  local a = ArrayListAdapter(activity)
  for i = 1, #list do
    local item = list[i]
    -- 单项失败不能连累整张面板:退化成纯文本,行还在,只是没有样式。
    local ok = pcall(function() a.add(item) end)
    if not ok then
      a.add(tostring(item))
    end
  end
  id.setAdapter(a)
end

--- 面板顶部的操作项(不是属性,点了执行动作)。
--
-- 这些项没有"值"也不该带说明,单独识别出来才能保证它们始终排在最前 ——
-- 原实现靠 `insertAt = 4` 这个硬编码位置来对齐,一旦模板里操作项数量变化
-- (GridLayout 有 4 个、TextView 只有 2 个)就会错位。
local COMMAND_ITEMS = {
  ["添加"] = true, ["删除"] = true, ["父控件"] = true, ["子控件"] = true,
}

--- 当前属性面板上每一行对应的**纯属性名**(与列表位置一一对应)。
--
-- ## 为什么需要这张表
--
-- 属性行现在可能是两行文本(`key = value` + 中文说明),从屏幕上"读回键名"
-- 已经不可靠:说明里含中文、" = " 也可能出现在说明中。所以点击回调改为
-- 按**位置**来查这张表,不再解析文本。
--
-- 顺带解决了另一个老问题:原实现用 `key = v.Text` 再 `gsub("% = .*","")`,
-- 一旦某个属性值本身含 " = "(比如 text = "a = b"),键名会被截错。
_M.attrKeys = {}

--- 把某个 View 设为当前选中,并按控件类型刷新属性面板内容。
--
-- 面板内容 = 该类型的常用属性模板 + 父容器带来的额外属性 + 该控件实际写过的属性。
--
-- ## 排序规则(1.7.1 调整)
--
--   操作项(添加/删除/) → 已设置的属性(有值的排前面,`id` 最靠前)
--   → 尚未设置的模板属性 → 其它未登记属性(按名排序)
--
-- 原实现是把已设置的属性逐条 `remove` 再 `insert` 到固定下标 4 处。
-- 那种写法有两个问题:
--
--  1. **位置会错**。`insertAt` 依赖"第 4 行是 id"这个隐含前提,
--     而 GridLayout 模板有 4 个操作项、TextView 只有 2 个,id 根本不在第 4 行;
--  2. **反复重排**。每次 `remove`/`insert` 都会触发一次 `notifyDataSetChanged`
--     与列表重排,属性多的控件(如 TextView 有 30 多个键)要重排几十次。
function _M.getCurr(v)
  curr = v.Tag
  currView = v
  fd_title.setText(tostring(v.Class.getSimpleName()))

  -- 1) 选模板
  local template
  if isInstance(v, GridLayout) then
    template = fds_grid
  elseif isView(v, LINEARLAYOUT_COMPAT) then
    template = fds_linear
  elseif isView(v, CAN_HAVE_CHILDREN) then
    template = fds_group
  elseif isView(v, TEXTVIEW_COMPAT) then
    template = fds_text
  elseif isView(v, IMAGEVIEW_COMPAT) then
    template = fds_image
  else
    template = fds_view
  end

  -- 2) 父容器带来的额外属性
  local parent = v.Parent
  local parentExtras = {}
  if isInstance(parent, LinearLayout) then
    parentExtras[1] = "layout_weight"
  elseif isInstance(parent, AbsoluteLayout) then
    parentExtras[1] = "layout_x"
    parentExtras[2] = "layout_y"
  elseif isInstance(parent, RelativeLayout) then
    for _, name in ipairs(relative) do
      parentExtras[#parentExtras + 1] = name
    end
  end

  -- 3) 合并成有序去重的键集合
  local seen = {}
  local order = {}
  local function push(key)
    if type(key) ~= "string" or seen[key] then return end
    seen[key] = true
    order[#order + 1] = key
  end

  local commands = {}
  for _, key in ipairs(template) do
    if COMMAND_ITEMS[key] then
      commands[#commands + 1] = key
    else
      push(key)
    end
  end
  for _, key in ipairs(parentExtras) do push(key) end

  -- 控件自己写过的属性(数字下标是子控件,不算属性)
  local extraKeys = {}
  for k in pairs(curr) do
    if type(k) == "string" and not seen[k] then
      extraKeys[#extraKeys + 1] = k
    end
  end
  table.sort(extraKeys)
  for _, key in ipairs(extraKeys) do push(key) end

  -- 4) 已设置的排前面(id 最靠前),未设置的按原顺序跟在后面
  local setKeys, unsetKeys = {}, {}
  for _, key in ipairs(order) do
    if curr[key] ~= nil then
      setKeys[#setKeys + 1] = key
    else
      unsetKeys[#unsetKeys + 1] = key
    end
  end

  local idIndex
  for i, key in ipairs(setKeys) do
    if key == "id" then idIndex = i break end
  end
  if idIndex and idIndex > 1 then
    table.remove(setKeys, idIndex)
    table.insert(setKeys, 1, "id")
  end

  -- 5) 一次性生成最终列表:操作项 + 已设置 + 未设置
  local keys, rows = {}, {}
  for _, key in ipairs(commands) do
    keys[#keys + 1] = key
    rows[#rows + 1] = key
  end
  for _, key in ipairs(setKeys) do
    keys[#keys + 1] = key
    rows[#rows + 1] = formatAttributeRow(key, curr[key])
  end
  for _, key in ipairs(unsetKeys) do
    keys[#keys + 1] = key
    rows[#rows + 1] = formatAttributeRow(key, nil)
  end

  _M.attrKeys = keys
  -- 只调一次 setAdapter:原实现逐条 insert/remove 会触发几十次列表重排
  _M.adapter(fd_list, rows)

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
      _M.getCurr(v)
    end
    return true
  end

  -- 其它动作(MOVE/CANCEL)也消费,否则滑动会穿透到用户布局自身的手势
  return true
end

return _M

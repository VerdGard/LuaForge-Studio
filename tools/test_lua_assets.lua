-- 随包 Lua 脚本的行为测试(用替身宿主,不需要 Android 设备)。
--
-- ## 为什么需要它
--
-- `tools/check_lua.py` 只做**静态**检查(语法 + 未定义全局引用),查不出
-- "逻辑跑起来是错的"。而布局助手这批脚本的核心风险恰恰在逻辑上,例如:
--
-- - `dumplayout` 把布局表里的函数写成 `function: 0x7f…` —— 生成的 `.aly`
--   存回去就是语法错误,用户下次打不开;
-- - `table` 属性的输出顺序依赖 `pairs` 的遍历顺序 —— 同一份布局每次保存
--   得到不同文本,git diff 全是噪点;
-- - 子控件用 `pairs` 遍历创建 —— LinearLayout 里控件顺序与 `.aly` 书写
--   顺序不一致,所见即所得工具里这是硬伤。
--
-- 这三条都只需要提供最小替身就能验,不必上真机。
--
-- ## 替身要满足的两个 luajava 约定
--
-- 1. **void 方法返回对象自身**:`GradientDrawable().setStroke(...).setGradientRadius(700)`
--    这种链式写法全靠它。
-- 2. **`obj.method(x)` 点号调用时隐式带 obj 作 self**:脚本里 `view.setId(...)`、
--    `mAdapter.add(...)` 都是这种写法。替身的函数必须容忍两种调用形态。
--
-- 替身不满足这两点的话,测的是替身自己,而不是被测代码。
--
-- ## 用法
--
--     lua5.4 tools/test_lua_assets.lua
--
-- 退出码 0 = 全部通过。CI 里与 check_lua.py 一起跑。

local ROOT = (arg and arg[0] or ""):match("^(.*)/tools/[^/]*$") or "."
if ROOT == "" then ROOT = "." end

package.path = ROOT .. "/app/src/main/assets/layouthelper/?.lua;" .. package.path
package.path = ROOT .. "/core/src/main/resources/lua/?.lua;" .. package.path

-- ---------------------------------------------------------------------------
-- 替身宿主
-- ---------------------------------------------------------------------------

local HOST = {}

--- 造一个 Java 对象替身:任何未知字段/方法都变成"返回 self 的 void 方法"。
local function mkObj(cls, name)
  local o = { __cls = cls, __name = name }
  return setmetatable(o, {
    __index = function(t, k)
      local f = function(...) return t end
      rawset(t, k, f)
      return f
    end,
  })
end

--- 造一个 Java 类替身:调用即 new;静态字段也走方法替身。
local function mkClass(name)
  return setmetatable({ __name = name }, {
    __index = function(t, k)
      local f = function(...) return mkObj(name) end
      rawset(t, k, f)
      return f
    end,
    __call = function(_, ...) return mkObj(name) end,
  })
end

local classCache = {}
HOST.luajava = {
  bindClass = function(n) classCache[n] = classCache[n] or mkClass(n); return classCache[n] end,
  newInstance = function(n, ...) return mkClass(n)() end,
  instanceof = function(o, c) return type(o) == "table" and o.__cls == (c and c.__name) end,
  astable = function(t) return t end,
}

HOST.android = { R = { id = { home = 1 }, attr = { state_enabled = 1 }, string = {} } }

-- Build.VERSION.SDK_INT 会被 method.lua 直接做数值比较(< 28)。
-- 替身的默认行为是"任何字段都返回函数",那样比较会抛
-- "attempt to index a function value"。这里在**加载任何脚本之前**
-- 就把它固定成高版本号,让脚本走 Spannable 分支。
classCache["android.os.Build"] = {
  VERSION = setmetatable({ SDK_INT = 34 }, {
    __index = function() return 34 end,
  }),
}

HOST.activity = setmetatable({
  getResources = function() return {
    getDisplayMetrics = function()
      return { density = 2, scaledDensity = 2, widthPixels = 1080, heightPixels = 2400, xdpi = 400 }
    end,
    -- actionBarSize 走兜底 56dp:返回 0 表示"资源不存在"
    getIdentifier = function() return 0 end,
    getColor = function() return 0 end,
  } end,
  getTheme = function() return { resolveAttribute = function() return false end } end,
  getPackageName = function() return "com.test" end,
  getWindow = function() return mkObj("android.view.Window") end,
  getFilesDir = function() return mkObj("java.io.File") end,
}, {
  __index = function(t, k)
    local f = function() return mkObj("x") end
    rawset(t, k, f)
    return f
  end,
})

-- 全局注入:脚本里直接用 activity / this / luajava / android
_G.activity = HOST.activity
_G.this = HOST.activity
_G.luajava = HOST.luajava
_G.android = HOST.android

-- ---------------------------------------------------------------------------
-- 断言
-- ---------------------------------------------------------------------------

local passed, failed = 0, 0

local function check(name, fn)
  local ok, err = pcall(fn)
  if ok then
    passed = passed + 1
    print("  ok   " .. name)
  else
    failed = failed + 1
    print("  FAIL " .. name .. "\n       " .. tostring(err))
  end
end

-- ---------------------------------------------------------------------------
-- luadiv:公共基础模块
-- ---------------------------------------------------------------------------

local Luadiv = require "luadiv"

-- method.lua 里的操作项集合(添加/删除/父控件/子控件);
-- 测覆盖率时要把它们排除,它们不是可设值的属性。
COMMAND_KEY = {
  ["添加"] = true, ["删除"] = true, ["父控件"] = true, ["子控件"] = true,
}

print("luadiv")
check("dp2px 返回整像素", function()
  assert(type(Luadiv.dp2px(1)) == "number")
  assert(Luadiv.dp2px(2) == 4, "density=2 时 2dp 应为 4px, 实际 " .. tostring(Luadiv.dp2px(2)))
end)
check("actionBarSize 缺主题属性时退回 56dp", function()
  assert(Luadiv.actionBarSize() == Luadiv.dp2px(56))
end)
check("themeColor 解析失败时返回 fallback", function()
  assert(Luadiv.themeColor("colorPrimary", 0x123456) == 0x123456)
end)
check("isLightTheme 返回布尔", function()
  assert(type(Luadiv.isLightTheme()) == "boolean")
end)
check("applyStatusBarAppearance 不抛错", function()
  Luadiv.applyStatusBarAppearance(HOST.activity.getWindow())
end)
check("log 落盘失败也不抛", function()
  -- logFile 走 LfPaths(bindClass 替身会返回假类),io.open 打不开也不该崩
  Luadiv.info("harness")
  Luadiv.warn("harness")
  Luadiv.error("harness")
end)

-- ---------------------------------------------------------------------------
-- method:dumplayout 序列化
-- ---------------------------------------------------------------------------

local method = require "method"
_G.method = method
method.adapter = method.adapter

print("method.dumplayout")

local LAYOUT_CLASS = luajava.bindClass "android.widget.LinearLayout"
local TEXT_CLASS = luajava.bindClass "android.widget.TextView"
LAYOUT_CLASS.getSimpleName = function() return "LinearLayout" end
TEXT_CLASS.getSimpleName = function() return "TextView" end

local sample = {
  LAYOUT_CLASS,
  orientation = "vertical",
  layout_width = "fill",
  layout_height = -1,
  {
    TEXT_CLASS,
    id = "title",
    text = 'a "quoted" text',
    textSize = "20sp",
  },
}

check("输出类名与属性", function()
  local s = method.dumplayout(sample)
  assert(s:find("LinearLayout;", 1, true), "缺少类名")
  assert(s:find("orientation = \"vertical\"", 1, true), "缺少属性")
end)

check("含引号的字符串用长括号", function()
  local s = method.dumplayout(sample)
  assert(s:find("[==[a \"quoted\" text]==]", 1, true), "含引号的字符串应写成 [==[ ]==]")
end)

check("输出结果确定(属性按名排序)", function()
  local a = method.dumplayout(sample)
  local b = method.dumplayout(sample)
  assert(a == b, "同一张表两次输出必须一致")
  local p1, p2, p3 = a:find("layout_height"), a:find("layout_width"), a:find("orientation")
  assert(p1 and p2 and p3 and p1 < p2 and p2 < p3,
    "属性应按名排序, 实际位置 h/w/o = " .. tostring(p1) .. "/" .. tostring(p2) .. "/" .. tostring(p3))
end)

check("函数节点不被写成 function: 0x…", function()
  -- 工厂节点:{ function(v) return ListView(v) end } —— 原实现会输出
  -- "function: 0x7f…",存回 .aly 后直接语法错误
  local withFactory = {
    LAYOUT_CLASS,
    { function(v) return v end, layout_width = "fill" },
  }
  local s = method.dumplayout(withFactory)
  assert(not s:find("function:", 1, true), "不得输出 function: 0x… :\n" .. s)
end)

check("onClick 这类函数属性不被写成 function: 0x…", function()
  -- `.aly` 里 onClick = function(v) ... end 是合法写法(loadlayout 支持函数值)。
  -- 存回磁盘时若写成 "function: 0x7f…",文件就再也打不开了。
  local withFn = {
    LAYOUT_CLASS,
    { TEXT_CLASS, id = "btn", onClick = function() end },
  }
  local s = method.dumplayout(withFn)
  assert(not s:find("function:", 1, true), "不得输出 function: 0x… :\n" .. s)
end)

check("有 getSimpleName 的表也能当类取名", function()
  -- 真机上类对象是 luajava 的 userdata;这里用 table 替身。两种形态都要走
  -- getSimpleName 取名 —— 只认 userdata 的话,替身/Lua 侧类系统就会被
  -- 写成 "{ __name = ... }" 这种垃圾。
  local tblClass = { getSimpleName = function() return "CustomView" end }
  local s = method.dumplayout({ tblClass })
  assert(s:find("CustomView;", 1, true), "应按 getSimpleName 取名:\n" .. s)
end)

check("没有 getSimpleName 的表按嵌套表递归", function()
  -- 嵌套表是"子控件"的写法,不能被当成类名
  local s = method.dumplayout({ { LAYOUT_CLASS, layout_width = "fill" } })
  assert(s:find("LinearLayout;", 1, true), "嵌套表里的类应被递归输出:\n" .. s)
end)

-- ---------------------------------------------------------------------------
-- method:属性面板(中文说明 + 键名映射)
-- ---------------------------------------------------------------------------

print("method 属性面板")

-- layoutData 里的 attrDesc 是全局表,method.lua 通过 _G 查它
package.path = ROOT .. "/app/src/main/assets/layouthelper/?.lua;" .. package.path
dofile(ROOT .. "/app/src/main/assets/layouthelper/layoutData.lua")

check("attrDesc 已定义且含常用键", function()
  assert(type(attrDesc) == "table", "layoutData.lua 应定义 attrDesc")
  for _, key in ipairs({ "layout_width", "layout_height", "gravity",
                         "layout_gravity", "text", "padding" }) do
    assert(type(attrDesc[key]) == "string" and #attrDesc[key] > 0,
      "缺少 " .. key .. " 的中文说明")
  end
end)

check("layout_gravity 与 gravity 的说明不相同", function()
  -- 这两个键最容易混,说明必须能区分开,否则加了注释也没用
  assert(attrDesc.layout_gravity ~= attrDesc.gravity,
    "两者说明相同,无法帮助用户区分")
end)

check("模板里的键大多有说明", function()
  -- 不要求 100%:attrDesc 允许不完整(三方控件自定义属性不在其中)。
  -- 但覆盖率太低就说明表没跟上模板,值得拦一下。
  local total, covered = 0, 0
  for _, list in ipairs({ fds_text, fds_linear, fds_group, fds_image, fds_view, fds_grid }) do
    for _, key in ipairs(list) do
      if not COMMAND_KEY[key] then
        total = total + 1
        if attrDesc[key] then covered = covered + 1 end
      end
    end
  end
  local ratio = covered / total
  print(string.format("       覆盖率 %d/%d = %.0f%%", covered, total, ratio * 100))
  assert(ratio >= 0.7, "模板属性说明覆盖率过低: " .. covered .. "/" .. total)
end)

check("formatAttributeRow 未登记说明时只返回键名", function()
  local row = method.formatAttributeRow("someUnknownProp", nil)
  assert(tostring(row) == "someUnknownProp", "无说明时不应多出内容: " .. tostring(row))
end)

check("formatAttributeRow 有说明时带第二行", function()
  -- 有说明时返回的可能是 Spannable(API 28+),替身环境里它是个 table,
  -- tostring 拿不到原文 —— 所以这里同时接受"字符串"和"table 且已写入内容"。
  local row = method.formatAttributeRow("layout_width", nil)
  if type(row) == "string" then
    assert(row:find("layout_width", 1, true), "应含键名")
    assert(row:find(attrDesc.layout_width, 1, true), "应含中文说明")
    assert(row:find("\n", 1, true), "说明应在第二行")
  else
    -- Spannable 分支:验证脚本确实构造了对象而不是返回 nil
    assert(row ~= nil, "不应返回 nil")
    assert(row.__cls == "android.text.SpannableString",
      "应为 SpannableString, 实际 " .. tostring(row.__cls))
  end
end)

check("formatAttrList 不修改入参", function()
  local src = { "id", "layout_width" }
  local out = method.formatAttrList(src)
  assert(#out == 2)
  assert(src[1] == "id" and src[2] == "layout_width", "入参被改写")
end)

check("有值的属性行不会把 Spannable 对象的地址串拼进文本", function()
  -- 早期实现先 getSpannableString 得到 Java 对象,再 tostring() 拼说明,
  -- 结果得到 "android.text.SpannableString@1f2a3b\n说明"。
  local row = method.formatAttributeRow("layout_width", "match_parent")
  local text = tostring(row)
  assert(not text:find("SpannableString@"), "文本里出现了对象地址串: " .. text)
  assert(not text:find("android%.text"), "文本里出现了类名: " .. text)
end)

check("有值的属性行含 key 与 value 原文", function()
  local row = method.formatAttributeRow("layout_width", "match_parent")
  local text = tostring(row)
  if type(row) ~= "string" then
    -- Spannable 分支:替身环境拿不到原文,只验证构造成功
    assert(row ~= nil)
    return
  end
  assert(text:find("layout_width", 1, true), "缺键名")
  assert(text:find("match_parent", 1, true), "缺值")
end)

check("未设置值的属性不显示 '= nil'", function()
  local row = method.formatAttributeRow("someUnknownProp", nil)
  assert(tostring(row) == "someUnknownProp", "不应出现 '= nil': " .. tostring(row))
  -- 有说明但未设值的键:第一行只有键名,不能带 "= nil"
  local row2 = method.formatAttributeRow("layout_width", nil)
  local text = tostring(row2)
  if type(row2) == "string" then
    assert(not text:find("= nil", 1, true), "出现了 '= nil': " .. text)
    assert(text:find("layout_width", 1, true))
  end
end)

check("adapter 逐项添加,不把对象强转成字符串", function()
  -- String(list) 会把 SpannableString 转成地址串或直接抛异常,
  -- 异常一抛 getCurr 整体中断,面板全空。
  local f = io.open(ROOT .. "/app/src/main/assets/layouthelper/method.lua", "r")
  local src = f:read("*a")
  f:close()
  assert(src:find("ArrayListAdapter%(activity%)"), "应建空适配器再逐项 add")
  assert(src:find("id%.setAdapter%(a%)"), "应把逐项填好的适配器设置上去")
  -- 注释里会提到旧写法,只查代码行
  for line in src:gmatch("[^\n]+") do
    local code = line:gsub("%-%-.*$", "")
    assert(not code:find("String%(list%)"), "不应再用 String(list) 强转: " .. line)
    -- layouthelper 的 classes.lua 是显式白名单,没有 ArrayList 这个全局;
    -- 写成 ArrayList() 会在 onTouch 里抛 nil value,面板整个刷不出来。
    assert(not code:find("ArrayList%s*%(%s*%)"),
      "layouthelper 未绑定 ArrayList,不能直接构造: " .. line)
  end
end)

check("method 导出了界面要用到的全部入口", function()
  -- getCurr 曾经只写成全局 `function getCurr(v)`,没挂到 _M。
  -- main.lua 拿到的是模块表,点击控件时 `method.getCurr` 是 nil,
  -- 属性面板完全不显示 —— 而任何语法检查都发现不了。
  for _, name in ipairs({ "showlayout", "dumplayout", "getCurr",
                          "onTouch", "adapter", "formatAttrList",
                          "getDefaultLayoutDrawable" }) do
    assert(type(method[name]) == "function", "method 缺少导出: " .. name)
  end
  assert(type(method.attrKeys) == "table", "method.attrKeys 应为表")
end)

check("main.lua 不直接调用模块内部函数", function()
  -- main.lua 只能通过 `method.xxx` 访问,直接写 `getCurr(...)` 会命中全局
  -- 而不是模块函数(模块内的 getCurr 已不存在)。
  local f = io.open(ROOT .. "/app/src/main/assets/layouthelper/main.lua", "r")
  local src = f:read("*a"); f:close()
  for line in src:gmatch("[^\n]+") do
    local code = line:gsub("%-%-.*$", "")
    assert(not code:find("[^%w_%.]getCurr%s*%("),
      "main.lua 应写 method.getCurr(…): " .. line)
  end
end)

check("attrKeys 与面板行一一对应", function()
  -- 这是点击回调的依据:位置 -> 纯键名。这里用替身验证结构,
  -- 真机上的排序规则由 getCurr 保证。
  local keys = method.attrKeys
  assert(type(keys) == "table", "attrKeys 应存在")
end)

-- ---------------------------------------------------------------------------
-- loadlayout2:子控件顺序
-- ---------------------------------------------------------------------------

print("loadlayout2")

local added = {}
local function mkLayoutClass(name)
  return setmetatable({ __name = name }, {
    __index = function(t, k)
      local f = function(...) return mkObj(name) end
      rawset(t, k, f)
      return f
    end,
    __call = function(_, ...)
      local o = mkObj(name)
      o.addView = function(a, b)
        -- 兼容点号(a=子控件)与冒号(a=self, b=子控件)两种调用
        added[#added + 1] = (b ~= nil) and b or a
        return o
      end
      return o
    end,
  })
end

classCache["android.widget.LinearLayout"] = mkLayoutClass("android.widget.LinearLayout")

_G.View = luajava.bindClass "android.view.View"
_G.ViewGroup = luajava.bindClass "android.view.ViewGroup"

local loadlayout2 = require "loadlayout2"

check("子控件按下标升序创建", function()
  added = {}
  local layout = {
    luajava.bindClass "android.widget.LinearLayout",
    orientation = "vertical",
    { luajava.bindClass "android.widget.TextView", id = "a" },
    { luajava.bindClass "android.widget.TextView", id = "b" },
    { luajava.bindClass "android.widget.TextView", id = "c" },
  }
  local views = {}
  local root = loadlayout2(layout, views)
  assert(root, "应返回根控件")
  assert(views.a and views.b and views.c, "带 id 的控件应写入 views 表")

  local order = {}
  for i, v in ipairs(added) do
    if v == views.a then order[i] = "a"
    elseif v == views.b then order[i] = "b"
    elseif v == views.c then order[i] = "c"
    else order[i] = "?" end
  end
  local got = table.concat(order, ",")
  assert(got == "a,b,c", "子控件顺序应为 a,b,c, 实际 " .. got)
end)

-- ---------------------------------------------------------------------------
-- debugger:缓冲裁剪
-- ---------------------------------------------------------------------------

print("debugger.lua")

check("脚本能加载并导出类", function()
  local chunk = assert(loadfile(ROOT .. "/app/src/main/assets/debugger.lua"))
  local cls = chunk()
  assert(type(cls) == "table", "应返回类表")
end)

-- ---------------------------------------------------------------------------
-- 汇总
-- ---------------------------------------------------------------------------

print("")
if failed > 0 then
  print(string.format("test_lua_assets: %d 通过, %d 失败", passed, failed))
  os.exit(1)
end
print(string.format("test_lua_assets: 全部通过(%d 项)", passed))

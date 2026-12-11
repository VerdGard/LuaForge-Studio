-- 布局助手入口(在 LuaActivity 里执行,界面用 loadlayout / loadlayout2 搭建)。
--
-- ## 职责
--
-- 1. 取调用方(编辑器)传进来的 `.aly` 文本与所在路径;
-- 2. 把 `.aly` 解析成布局表;
-- 3. 用 `loadlayout2` 渲染到界面上,并把每个控件挂上"点选/改属性"的交互;
-- 4. 保存时用 `method.dumplayout` 把改过的布局表序列化回 `.aly` 文本,
--    通过 `RESULT_OK` + `layout_result` 交回编辑器。
--
-- ## 1.7.1 的几处修正
--
-- - **不再用 `try/catch` 语法**:那是本项目的解析器扩展,`luac` 不认,
--   导致这个文件无法进静态检查(CI 里 `luac -p` 直接报语法错)。改用
--   标准 `pcall` —— 语义一致,且换来可检查性。
-- - **缺参数不再崩在无关行**:`luapath` 为 nil 时原实现会在
--   `luapath:gsub(...)` 抛 "attempt to index a nil value",提示完全看不出
--   真实原因。现在先校验再给可读错误。
-- - **状态栏按主题走**、**不再隐藏导航栏**:原实现无条件
--   `LIGHT_STATUS_BAR | HIDE_NAVIGATION`,深色主题下状态栏图标看不清,
--   三键导航还被整个藏掉。
-- - **日志统一到 luadiv**:原实现自带一份"解析日志路径 + 追加一行",
--   与 `loadlayout2.lua` 里那份重复,两边格式一旦不同就得改两处。

local bindClass = luajava.bindClass
local Luadiv = require "luadiv"

-- 声明:后面会赋值的模块表
local layout_main

require "classes"
require "layoutData"
method = require "method"

-- 类绑定集中在最前面:下面的 `fatal` 会用到对话框类,而 Lua 的 local 必须
-- 先声明后可见 —— 把绑定放在函数之后,函数体里的同名标识符会解析成全局 nil,
-- 于是"出错时弹提示"这条兜底路径本身也崩掉,现场只剩一个空白的 Activity。
local ArrayExpandableListAdapter = bindClass "android.widget.ArrayExpandableListAdapter"
local MaterialAlertDialogBuilder = bindClass "com.google.android.material.dialog.MaterialAlertDialogBuilder"
local View = bindClass "android.view.View"
local File = bindClass "java.io.File"
local MyBottomSheetDialog = require "MyBottomSheetDialog"
local loadlayout = require "loadlayout"
local loadlayout2 = require "loadlayout2"

--- 往运行时日志追加一行(标签固定 Layouthelper)。
-- 保留全局 `Error` / `Info`:布局助手的其它脚本与历史日志都按这两个名字调用。
function Error(msg) Luadiv.error(msg) end
function Info(msg) Luadiv.info(msg) end

--- 致命错误:记日志 + 提示用户 + 关闭助手。
--
-- 原实现是"print + Error + activity.finish()"三连,写三遍。更麻烦的是
-- `activity.finish()` 之后调用方拿不到失败原因(只有 RESULT_CANCELED),
-- 用户看到的只是"预览闪一下没了"。这里统一走这个出口,并在日志里保留细节。
local function fatal(title, detail)
  local msg = title .. (detail and ("\n" .. tostring(detail)) or "")
  Luadiv.error(msg)
  print("[Layouthelper] " .. msg)
  pcall(function()
    MaterialAlertDialogBuilder(activity)
      .setTitle("布局助手")
      .setMessage(msg)
      .setPositiveButton("确定", nil)
      .show()
  end)
end

local intent = activity.getIntent()
local layoutContent = intent.getStringExtra("layout_content")
local luapath = intent.getStringExtra("luapath")
-- 三方控件支持:Kotlin 侧设置经 extra 传入,未传则保持默认放行
_G.THIRD_PARTY_WIDGET_SUPPORT = intent.getBooleanExtra("third_party_widget_support", true)

-- 参数校验放在最前面:缺哪个就说哪个,不要让它在几十行之后以
-- "attempt to index a nil value" 的形式暴露。
if layoutContent == nil or layoutContent:match("^%s*$") then
  fatal("没有收到布局内容,无法打开布局助手。")
  activity.finish()
  return
end
if luapath == nil or luapath == "" then
  fatal("没有收到布局文件路径,无法解析相对资源。")
  activity.finish()
  return
end

-- 布局文件所在目录(用于 `src` 这类相对路径属性)
_G.luadir = luapath:gsub("/[^/]+$", "")

-- ---------------------------------------------------------------------------
-- 三方控件:预载项目 libs 下的 dex/jar,并打通宿主 classpath 之外的装载器链
-- ---------------------------------------------------------------------------
-- 背景:`luajava.bindClass` 走 `Class.forName`,只查宿主 APK 的 classpath,
-- 看不到 `activity.loadDex` 追加的 DexClassLoader。所以 `.aly` 里的裸类名与
-- 全限定名字符串都要经下面的装载器链解析。
--
-- 整段逻辑用函数包起来:它只在开关打开时执行,失败也只是"三方控件不可用",
-- 不该让助手起不来。
local function prepareThirdPartyWidgets()
  local libFiles = {}
  local libsDir = File(luadir .. "/libs")
  local libsExists = libsDir.exists()

  if libsExists then
    local ls = libsDir.listFiles()
    for n = 0, (ls and #ls or 0) - 1 do
      local f = ls[n]
      local name = f.getName()
      -- 跳过构建期写的清单(.merged_dex/.merged_so):它们不是可加载的库,
      -- 拿去 loadDex 只会报 "not a valid dex"
      if name:sub(1, 1) ~= "." and (name:find("%.dex$") or name:find("%.jar$")) then
        local ok, err = pcall(function() activity.loadDex(f.getAbsolutePath()) end)
        if not ok then
          Luadiv.warn("加载三方 dex 失败: " .. name .. " " .. tostring(err))
        end
        libFiles[#libFiles + 1] = { name = name, path = f.getAbsolutePath() }
      end
    end
  end

  local loaders = luajava.astable(activity.getClassLoaders())

  local function loadFromLoaders(className)
    for i = 1, #loaders do
      local ok, c = pcall(function() return loaders[i].loadClass(className) end)
      if ok and c then return c end
    end
    return nil
  end

  -- 统一类解析入口:宿主 classpath → dex 装载器链(loadlayout2 解析 FQN 走这里)
  _G.__luaforgeResolveClass = function(className)
    local ok, c = pcall(bindClass, className)
    if ok and c then return c end
    return loadFromLoaders(className)
  end

  -- 裸类名支持:枚举 libs 内 dex 的类表,建立 简单名 → 全限定名 映射。
  --
  -- Android 14+ 会拒绝打开"原文件可写"的 DexFile,所以优先用 loadDex 第一步
  -- 落在 private_libs 下的只读副本。
  local simpleToFull = {}
  local dexEntryCount = 0
  local okDexFile, DexFile = pcall(bindClass, "dalvik.system.DexFile")
  if okDexFile then
    for i = 1, #libFiles do
      local f = libFiles[i]
      local candidates = {
        activity.getFilesDir().getAbsolutePath() .. "/private_libs/" .. f.name,
        f.path
      }
      for k = 1, #candidates do
        local ok, count = pcall(function()
          local df = DexFile(candidates[k])
          local e = df.entries()
          local n = 0
          while e.hasMoreElements() do
            local full = tostring(e.nextElement())
            -- 跳过内部类(Name$Inner):布局里写不出这个名字
            if not full:find("%$") then
              local short = full:match("[%w_]+$")
              if short and not simpleToFull[short] then
                simpleToFull[short] = full
              end
            end
            n = n + 1
          end
          df.close()
          return n
        end)
        if ok and count > 0 then
          dexEntryCount = dexEntryCount + count
          break
        end
      end
    end
  end

  -- `.aly` 里出现的裸标识符 → 从 dex 类表匹配简单名,经装载器链解析为类。
  -- 只处理文本里真实出现的标识符,避免无谓的类加载开销。
  local registered = {}
  if layoutContent then
    local seen = {}
    for ident in layoutContent:gmatch("[%a_][%w_]*") do
      if not seen[ident] then
        seen[ident] = true
        if _G[ident] == nil and simpleToFull[ident] then
          local c = loadFromLoaders(simpleToFull[ident])
          local okView, isView = pcall(function() return View.isAssignableFrom(c) end)
          if c and okView and isView then
            _G[ident] = c
            registered[#registered + 1] = ident .. "->" .. simpleToFull[ident]
          end
        end
      end
    end
  end

  -- 三方控件注册:从 dex 类表挑出 View 子类,注册为全局并加入「添加控件」列表,
  -- 同时暴露解析器供对话框懒解析未预先注册的三方类
  _G.__lfThirdParty = { resolve = loadFromLoaders, map = simpleToFull }
  local tpNames = {}
  do
    -- 上限 80:面板是给人翻的,几百个自动发现的三方类只会淹没常用控件
    local cap = 80
    for short, full in pairs(simpleToFull) do
      if #tpNames >= cap then break end
      if _G[short] == nil then
        local okC, c = pcall(loadFromLoaders, full)
        if okC and c then
          local okV, isV = pcall(function() return View.isAssignableFrom(c) end)
          if okV and isV then
            _G[short] = c
            tpNames[#tpNames + 1] = short
          end
        end
      end
    end
    table.sort(tpNames)
  end
  if #tpNames > 0 and ns and wds then
    ns[#ns + 1] = "Third-party"
    wds[#wds + 1] = tpNames
    if ns2 then ns2[#ns2 + 1] = "三方控件" end
    if wds2 then wds2[#wds2 + 1] = {} end
  end

  -- 诊断埋点:装载器数、dex 类表规模、注册结果。
  -- 项目无三方库时 loaders=0/scanned=0 属正常,记录为 INFO 而非 ERROR。
  Luadiv.info(table.concat({
    "dex_loaders=" .. tostring(#loaders),
    "third_party=true",
    "libs=" .. luadir .. "/libs",
    "libs_exists=" .. tostring(libsExists),
    "lib_files=" .. tostring(#libFiles),
    "scanned=" .. tostring(dexEntryCount),
    "registered=" .. tostring(#registered),
    "third_party_views=" .. tostring(#tpNames),
  }, " "))
  Luadiv.info("registered: " ..
    ((registered and #registered > 0) and table.concat(registered, ",") or "(none)"))
end

-- 三方控件发现失败仅意味着"面板里少几个三方控件",不能拖垮整个助手
if _G.THIRD_PARTY_WIDGET_SUPPORT then
  local ok, err = pcall(prepareThirdPartyWidgets)
  if not ok then
    Luadiv.warn("三方控件准备失败,已降级为仅内置控件: " .. tostring(err))
  end
end

-- ---------------------------------------------------------------------------
-- 解析 .aly 文本
-- ---------------------------------------------------------------------------
-- `.aly` 是"返回一张布局表的表达式",所以前面补 `return` 再交给 load。
-- 用 `load` 而不是 `loadstring`:本项目两者等价(loadstring 是兼容别名),
-- 但 `load` 是 5.2+ 的标准名字,写新代码没有理由用旧名。
-- 第二个参数给 chunk 名,报错时会显示 "layout_preview:3:" 而不是
-- "string:3:",排查时能直接对上文件。
do
  local chunk, err = load("return " .. layoutContent, "@layout_preview", "t")
  local ok = false
  if chunk then
    ok, layout_main = pcall(chunk)
    if not ok then err = layout_main end
  end
  if not ok then
    fatal("布局字符串解析失败,请检查 .aly 语法。", err)
    activity.finish()
    return
  end
  if type(layout_main) ~= "table" then
    fatal("布局文件必须返回一张表(如 { LinearLayout, ... }),实际得到 " .. type(layout_main) .. "。")
    activity.finish()
    return
  end
end

-- ---------------------------------------------------------------------------
-- 搭外壳界面
-- ---------------------------------------------------------------------------
-- 链式写法依赖 luajava 的"void 方法返回对象自身"约定,这里拆开写以便出错时
-- 能定位到具体哪一步(原实现一条链上五步,任一步失败都只报同一行)。
do
  local ok, err = pcall(function()
    activity.setContentView(loadlayout("layouthelper"))
    activity.setSupportActionBar(toolbar)
    activity.getSupportActionBar().setDisplayHomeAsUpEnabled(true)
  end)
  if not ok then
    fatal("布局助手界面初始化失败。", err)
    activity.finish()
    return
  end
  -- 状态栏图标按主题明暗走;不再隐藏导航栏(原实现会隐藏,三键用户无法返回)
  Luadiv.applyStatusBarAppearance(activity.getWindow())
end

do
  local ok, err = pcall(function()
    root.addView(loadlayout2(layout_main, {}))
  end)
  if not ok then
    fatal("不支持编辑此布局。", err)
    activity.finish()
    return
  end
end

-- ---------------------------------------------------------------------------
-- 属性面板
-- ---------------------------------------------------------------------------

-- 属性列表对话框
fd_dlg = MyBottomSheetDialog(activity).setView("dialog_item")
fd_list, fd_title = mDialogListView, mDialogTitle

-- 属性可选值(枚举型属性点开后列出候选)
checks = {}
checks.layout_width = { "match_parent", "wrap_content", "Fixed size..." }
checks.layout_height = { "match_parent", "wrap_content", "Fixed size..." }
checks.ellipsize = { "start", "end", "middle", "marquee" }
checks.singleLine = { "true", "false" }
checks.fitsSystemWindows = { "true", "false" }
checks.orientation = { "vertical", "horizontal" }
checks.gravity = {
  "left", "top", "right", "bottom", "start", "center", "end",
  "bottom|end", "end|center", "left|center", "top|center", "bottom|center",
}
checks.layout_gravity = {
  "left", "top", "right", "bottom", "start", "center", "end",
  "bottom|end", "end|center", "left|center", "top|center", "bottom|center",
}
checks.scaleType = {
  "matrix", "fitXY", "fitStart", "fitCenter", "fitEnd",
  "center", "centerCrop", "centerInside",
}

--- 递归收集项目目录下的图片,作为 `src` 属性的候选。
local function addDir(out, dir, f)
  local ls = f.listFiles()
  if not ls then return end
  for n = 0, #ls - 1 do
    local name = ls[n].getName()
    if ls[n].isDirectory() then
      addDir(out, dir .. name .. "/", ls[n])
    else
      local lname = name:lower()
      if lname:find("%.jpe?g$") or lname:find("%.png$") or lname:find("%.webp$")
        or lname:find("%.bmp$") or lname:find("%.gif$") then
        out[#out + 1] = dir .. name
      end
    end
  end
end

checks.src = function()
  local src = {}
  addDir(src, "", File(luadir))
  return src
end

-- 子视图列表对话框
cd_dlg = MyBottomSheetDialog(activity).setView("dialog_item")
cd_list, cd_title = mDialogListView, mDialogTitle

-- 可选属性值对话框
check_dlg = MyBottomSheetDialog(activity).setView("dialog_item")
check_list, check_title = mDialogListView, mDialogTitle

chids = {}

--- 属性改动后重渲染;渲染失败则回滚该属性并报错。
--
-- 原实现把"改 → 渲染 → 失败回滚"这三步在四个回调里各写一遍(共 4 段
-- 几乎相同的 12 行)。这里收成一个函数,回滚逻辑不会在某处漏写。
local function applyAttributeChange(key, newValue)
  local old = curr[key]
  curr[key] = newValue
  local ok, view = pcall(loadlayout2, layout_main, {})
  if ok then
    method.showlayout(view)
    return true
  end
  curr[key] = old
  print(tostring(view))
  Error("设置属性失败: " .. tostring(key) .. " = " .. tostring(newValue) .. "\n" .. tostring(view))
  -- 渲染失败时把界面恢复到改动前的样子,否则用户看到的是一片空白
  local recoverOk, recovered = pcall(loadlayout2, layout_main, {})
  if recoverOk then method.showlayout(recovered) end
  return false
end

fd_list.onItemClick = function(l, v, p, i)
  fd_dlg.dismiss()

  -- 按**位置**取属性名,不再从行文本里解析。
  --
  -- 1.7.1 起属性行变成两行(`key = value` + 中文说明),而且说明里可能
  -- 本身就含 " = " 或中文括号 —— 再按 " 之类字符去截取必然出错。
  -- `method.getCurr` 会把每一行对应的纯键名写进 `method.attrKeys`,
  -- 位置与列表一一对应。
  local fd = method.attrKeys[p + 1]
  if fd == nil then
    Luadiv.warn("属性面板行号越界: " .. tostring(p))
    return
  end

  local candidates = checks[fd]
  if candidates then
    check_title.setText(fd)
    if type(candidates) == "table" then
      method.adapter(check_list, candidates)
    else
      method.adapter(check_list, candidates(fd))
    end
    check_dlg.show()
    return
  end

  -- `func` 挂了元表:已登记的操作用自己的实现,未登记的一律回退成
  -- "编辑该属性的文本值"。所以这里正常情况下总能拿到函数;
  -- 保留类型判断是为了万一有人把 func 的元表去掉,不至于抛
  -- "attempt to call a nil value" 让整个面板失效。
  local handler = func[fd]
  if type(handler) == "function" then
    handler()
  else
    Luadiv.warn("未知属性操作: " .. tostring(fd))
  end
end

cd_list.onItemClick = function(l, v, p, i)
  local child = chids[p]
  cd_dlg.dismiss()
  if child then method.getCurr(child) end
end

check_list.onItemClick = function(l, v, p, i)
  local picked = tostring(v.text)
  local key = tostring(check_title.Text)
  if #picked == 0 or picked == "none" then
    picked = nil
  elseif picked == "Fixed size..." then
    check_dlg.dismiss()
    local handler = func[key]
    if type(handler) == "function" then handler() end
    return
  end
  check_dlg.dismiss()
  applyAttributeChange(key, picked)
end

-- ---------------------------------------------------------------------------
-- 编辑操作
-- ---------------------------------------------------------------------------
func = {}

func["添加"] = function()
  add_title.setText(tostring(currView.Class.getSimpleName()))
  -- 每次打开都先把所有分类收起来,否则上次展开的那一组会停在展开态,
  -- 面板一打开就是几十个控件铺满整屏。
  --
  -- 原实现写的是 `if n ~= i then el.collapseGroup(n) end`,而 `i` 在这里
  -- 从未被赋值(它是更外层回调的形参,不在本函数作用域内)——
  -- 于是 `n ~= i` 恒为真、全部收起,行为上是"碰巧正确",但读代码的人
  -- 会以为"当前分类保持展开"。这里直接写成无条件收起,与真实行为一致。
  for n = 0, #ns - 1 do
    el.collapseGroup(n)
  end
  add_dlg.show()
end

func["删除"] = function()
  local gp = currView.Parent.Tag
  if gp == nil then
    print("顶部控件可能不会被删除")
    return
  end
  -- 从父表里摘掉当前控件的布局子表。注意 `curr` 是布局表(不是 View),
  -- 所以按引用比较,不能用下标。
  for k, v in ipairs(gp) do
    if v == curr then
      table.remove(gp, k)
      break
    end
  end
  method.showlayout(loadlayout2(layout_main, {}))
end

func["父控件"] = function()
  local p = currView.Parent
  if p.Tag == nil then
    print("已经是顶部控件")
  else
    method.getCurr(p)
  end
end

func["子控件"] = function()
  chids = {}
  local arr = {}
  for n = 0, currView.ChildCount - 1 do
    local chid = currView.getChildAt(n)
    chids[n] = chid
    arr[#arr + 1] = chid.Class.getSimpleName()
  end
  cd_title.setText(tostring(currView.Class.getSimpleName()))
  method.adapter(cd_list, arr)
  cd_dlg.show()
end

-- 添加控件对话框
add_dlg = MyBottomSheetDialog(activity).setView("dialog_expandablelist")
el, add_title = mDialogListView, mDialogTitle

local mAdapter = ArrayExpandableListAdapter(activity)

-- 类名与中文显示名合并:两表以 wds 为准,任一侧缺失都容错。
-- 原实现在循环里顺手把 `ns[k]` 覆盖成 `ns2[k] or ""`,而 `wds2` 又从没被
-- 读过 —— 分类名与中文名各写一遍却没真正用上。这里只做"合并显示",
-- 不再就地改写数据表(改的是列表适配器的输入)。
for k, v in ipairs(wds) do
  local cn = wds2 and wds2[k]
  local labels = {}
  for idx = 1, #v do
    local name = v[idx]
    if name then
      labels[idx] = (cn and cn[idx]) and (name .. " - " .. cn[idx]) or name
    end
  end
  mAdapter.add((ns2 and ns2[k]) or (ns and ns[k]) or "", labels)
end

el.setAdapter(mAdapter)

el.onChildClick = function(l, v, g, c)
  local name = wds[g + 1] and wds[g + 1][c + 1]
  local cls = name and _G[name] or nil
  -- 三方控件可能尚未注册:按需经 dex 装载器懒解析
  if cls == nil and name and _G.__lfThirdParty and _G.__lfThirdParty.map[name] then
    cls = _G.__lfThirdParty.resolve(_G.__lfThirdParty.map[name])
  end
  if cls == nil then
    Error("无法解析控件类: " .. tostring(name))
    return
  end

  local w = { cls }
  table.insert(curr, w)
  local ok, view = pcall(loadlayout2, layout_main, {})
  if ok then
    method.showlayout(view)
  else
    -- 控件挂不上去就回滚,否则后续每次渲染都会带着这个坏条目一起失败
    table.remove(curr)
    print(tostring(view))
    Error("添加控件失败: " .. tostring(name) .. "\n" .. tostring(view))
  end
  add_dlg.dismiss()
end

--- 自由文本属性编辑框(枚举列表覆盖不到的值,比如具体像素/文本)。
local function createEditDialog(k)
  local ids = {}
  local dialog = MaterialAlertDialogBuilder(activity)
  dialog.setView(loadlayout("dialog_fileinput", ids))

  ids.content.setText(curr[k] or "")

  dialog.setPositiveButton("确定", function()
    local value = tostring(ids.content.Text)
    if #value == 0 then value = nil end
    applyAttributeChange(k, value)
  end)

  dialog.setNegativeButton("取消", nil)

  -- "无":显式把属性删掉(与"设成空字符串"不同 —— 前者会让控件回到默认值)
  dialog.setNeutralButton("无", function()
    applyAttributeChange(k, nil)
  end)

  return dialog, ids
end

-- 未在 func 里登记的操作名 → 一律按"编辑该属性的值"处理
setmetatable(func, {
  __index = function(t, k)
    return function()
      local dialog = createEditDialog(k)
      dialog.setTitle(k)
      dialog.show()
    end
  end
})

--- 保存并回传结果。
local function save()
  local ok, newLayoutStr = pcall(method.dumplayout, layout_main)
  if not ok then
    Error("序列化布局失败: " .. tostring(newLayoutStr))
    activity.setResult(activity.RESULT_CANCELED)
    activity.finish()
    return
  end
  local resultIntent = luajava.newInstance("android.content.Intent")
  resultIntent.putExtra("layout_result", newLayoutStr)
  activity.setResult(activity.RESULT_OK, resultIntent)
  activity.finish()
end

--- 保存图标:drawable 里写的是 #ff000000,深色主题下会变成"黑底黑字"看不见。
--
-- 菜单项图标不会自动跟随主题着色,必须显式给 tint。取色走主题属性
-- `textColorPrimary` —— 它是工具栏前景色的标准来源,浅色/深色主题下都会
-- 解析成与背景对比度足够的颜色。
local function themedSaveIcon()
  local ColorStateList = bindClass "android.content.res.ColorStateList"
  local R = bindClass "com.luaforge.studio.R"

  local icon = activity.getResources()
    .getDrawable(R.drawable.ic_content_save_outline, activity.getTheme())

  local color = Luadiv.themeColor("textColorPrimary", nil)
  if color then
    -- setTintList 保留图标形状与抗锯齿,只替换颜色
    pcall(function() icon.setTintList(ColorStateList.valueOf(color)) end)
  end
  return icon
end

function onCreateOptionsMenu(menu)
  menu.add("保存")
    .setShowAsAction(2)
    .setIcon(themedSaveIcon())
    .onMenuItemClick = function()
      save()
    end
end

function onOptionsItemSelected(item)
  if item.getItemId() == android.R.id.home then
    save()
  end
end

-- 返回键(4 = KEYCODE_BACK):不保存,直接回退
function onKeyDown(e)
  if e == 4 then
    activity.setResult(activity.RESULT_CANCELED)
    activity.finish()
    return true
  end
end

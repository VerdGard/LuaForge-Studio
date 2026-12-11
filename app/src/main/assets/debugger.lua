-- 调试浮窗(改编自 Aqora 的 debugger.lua,适配 LuaForge-Studio)
-- 原始脚本:/storage/emulated/0/debugger.lua
--
-- ## 适配点
--
-- 1. 移除 lambda 语法(本项目 lambda 为保留字),类系统改用普通函数实现
-- 2. 不替换全局 error()(会破坏 pcall/assert 语义),仅接管全局 onError
-- 3. 浮窗始终挂到运行界面的 DecorView(不使用系统级悬浮窗),
--    使其与运行界面同窗口:界面不可见即隐藏、界面销毁即移除
-- 4. 暴露 __lfDebugger / __lfDebuggerCount / __lfDebuggerDump / __lfDebuggerClear
--    供 IDE 与 MCP 读取
-- 5. 颜色优先读项目 Colors 模块,失败回退内置默认色
--
-- ## 1.7.1 的修正
--
-- - **菜单不再依赖 appcompat 的 XML 布局**。原实现用
--   `androidx.appcompat.widget.PopupMenu`,它 show() 时会 inflate
--   `abc_popup_menu_item_layout`,该布局引用 `?attr/actionBarSize` 一类
--   AppCompat 属性。而 LuaActivity **在 manifest 里没有指定主题**,用的是
--   系统默认 `Theme.DeviceDefault.Light.DarkActionBar` —— 不含这些属性,
--   于是 inflate 失败抛 UnsupportedOperationException,点浮球直接崩。
--   现在先照旧用 PopupMenu(主题合适时观感最好),失败时退回**纯代码构建**的
--   PopupWindow + ListView:不加载任何 XML,主题缺失也不崩。
-- - **缓冲裁剪从"每条一次"改成"批量一次"**。原来每次 print 都判断是否超限,
--   超了就 `table.remove(prints, 1)`,那是把整张表往前搬一格 —— 2000 条时
--   每次 print 都是 O(n) 的内存搬移。改为超过阈值后一次性裁到上限的 90%,
--   均摊下来接近 O(1)。
-- - **报错态会自己退回常态**。原来 setTextMode(ERROR) 之后浮球永远是红色
--   "Erroring",直到结束会话;现在查看过一次输出就恢复,否则"红球"会失去
--   提示意义。
-- - **删掉 readLog**。它用 `io.popen("logcat -d ...")`,而 Android 上的
--   io.popen 需要 root 才有可用 shell,普通设备只会返回空串 —— 是个只会
--   误导的接口,且从未被调用。

local SimpleClass = function (t)
  return setmetatable({}, {
    __call = function (_, context)
      local object = setmetatable({}, {
        __index = function (self, key)
          local member = t[key]
          if type(member) == "function" then
            -- 同时兼容点号 self.m(args) 与冒号 self:m(args) 两种调用:
            -- 冒号调用时首参即对象自身,此时丢弃它再前置注入 self。
            return function (first, ...)
              if first == self then
                return member(self, ...)
              end
              return member(self, first, ...)
            end
          end
          return member
        end
      })
      if type(t.new) == "function" then
        t.new(object, context)
      end
      return object
    end
  })
end

local bindClass = luajava.bindClass
local newInstance = luajava.newInstance
local android_R = bindClass "android.R"
local checkContext = function (c)
  assert(c, "The context of params could not be empty.")
end

local MaterialAlertDialogBuilder = bindClass "com.google.android.material.dialog.MaterialAlertDialogBuilder"
local AlertDialog = bindClass "androidx.appcompat.app.AlertDialog"

local showSthWithDialog = function (context, dialogTitle, sth)
  return MaterialAlertDialogBuilder(context)
    .setTitle(dialogTitle)
    .setItems(sth, {
      onClick = function (dialog, pos)
        MaterialAlertDialogBuilder(context)
          .setMessage(sth[pos + 1])
          .show()
          .findViewById(android_R.id.message)
          .setTextIsSelectable(true)
      end
    })
    .setPositiveButton(android_R.string.ok, nil)
    .setNegativeButton(android_R.string.cancel, nil)
    .show()
end

local SpannableString = bindClass "android.text.SpannableString"
local Typeface = bindClass "android.graphics.Typeface"
local StyleSpan = bindClass "android.text.style.StyleSpan"
local ForegroundColorSpan = bindClass "android.text.style.ForegroundColorSpan"
local Spanned = bindClass "android.text.Spanned"

-- 颜色:优先用项目的 Colors 模块(lua/Colors.lua),失败回退内置默认
local Colors
do
  local ok, mod = pcall(require, "Colors")
  if ok and type(mod) == "table" then
    Colors = mod
  else
    Colors = { colorPrimary = 0xFF6750A4, colorBackground = 0xFFFFFFFF }
  end
end

-- 安全取色:Colors 的 __index 会走 MaterialColors.getColor,可能抛错;失败回退默认值
local function themeColor(name, fallback)
  local ok, c = pcall(function () return Colors[name] end)
  if ok and type(c) == "number" then
    return c
  end
  return fallback
end

local PRINTS_ID = 0
local VARIABLES_ID = 1
local VARIABLE_TYPE_COLOUR = 0xff3D374E
-- 原版配色:常态胶囊 = Colors.colorPrimary,报错 = 0xffAA3437,文字 = Colors.colorBackground
local PILL_COLOR_ERROR = 0xffAA3437
local DEFAULT_PRIMARY = 0xFF6750A4
-- 浮窗 / 弹窗圆角半径(dp)
local CORNER_RADIUS_DP = 14
-- 打印缓冲上限:超过则裁剪最旧记录。
-- 调试浮窗会接管全局 print,长跑项目若无限追加会持续占用内存并加重 GC 卡顿。
local MAX_PRINTS = 2000
-- 触顶后一次裁到的目标条数(90%)。留一点余量,避免"刚裁完又立刻超限"。
local TRIM_TO = math.floor(MAX_PRINTS * 0.9)

local GradientDrawable = bindClass "android.graphics.drawable.GradientDrawable"

-- 生成圆角矩形 drawable
local function roundedDrawable(radiusPx)
  local d = GradientDrawable()
  d.setShape(GradientDrawable.RECTANGLE)
  d.setCornerRadius(radiusPx)
  return d
end

-- 把 PopupMenu 弹窗背景换成圆角矩形:
--   appcompat 的 mPopup 字段指向 MenuPopupHelper,其 setBackgroundDrawable 能圆角整个弹窗;
--   同时给内部 ListView 铺一层圆角背景兜底。任一环节失败都静默保持默认外观,不影响功能。
local function roundPopup(popup, radiusPx)
  pcall(function ()
    local field = popup.getClass().getDeclaredField("mPopup")
    field.setAccessible(true)
    local inner = field.get(popup)
    pcall(function () inner.setBackgroundDrawable(roundedDrawable(radiusPx)) end)
    pcall(function ()
      local lv = inner.getListView()
      if lv then
        lv.setBackground(roundedDrawable(radiusPx))
        lv.setDividerHeight(0)
      end
    end)
  end)
end

-- 纯代码构建的菜单(不加载任何 XML 布局)。
--
-- 为什么需要它:见文件头 "1.7.1 的修正"。LuaActivity 没有指定主题,
-- appcompat 的 PopupMenu 会因 `abc_popup_menu_item_layout` 解析不到
-- `?attr/actionBarSize` 而抛异常。这条兜底路径只用 ArrayListAdapter + ListView,
-- 不涉及主题属性,在系统默认主题下也能正常显示。
local function showCodeMenu(anchor, items, onPick)
  local ListView = bindClass "android.widget.ListView"
  local ArrayListAdapter = bindClass "android.widget.ArrayListAdapter"
  local String = bindClass "java.lang.String"
  local PopupWindow = bindClass "android.widget.PopupWindow"

  local context = anchor.getContext()
  local density = context.getResources().getDisplayMetrics().density
  local radiusPx = CORNER_RADIUS_DP * density

  local listView = ListView(context)
  listView.setDividerHeight(0)
  listView.setBackground(roundedDrawable(radiusPx))
  listView.setAdapter(ArrayListAdapter(context, String(items)))

  local popup = PopupWindow(listView, math.floor(220 * density), -2, true)
  pcall(function () popup.setBackgroundDrawable(roundedDrawable(radiusPx)) end)
  pcall(function () popup.setElevation(6 * density) end)
  pcall(function () popup.setOutsideTouchable(true) end)

  listView.setOnItemClickListener {
    onItemClick = function (parent, view, position, id)
      -- 先关再回调:回调里可能要弹新对话框(如 Prints 列表),
      -- 顺序反了会出现"对话框盖在菜单上"的观感问题
      pcall(function () popup.dismiss() end)
      onPick(position)
    end
  }

  pcall(function () popup.showAsDropDown(anchor) end)
  return popup
end

local Debugger = SimpleClass {
  ICON_MODE_INFO = 0,
  ICON_MODE_ERROR = 1,
  -- 注意:缓冲不在这里声明。类表是**所有实例共享**的,写在这会让新页面
  -- 继承旧页面的输出;缓冲在 new() 里按实例创建。

  new = function (self, context)
    checkContext(context)
    self.context = context

    local WindowManager = bindClass "android.view.WindowManager"
    local PixelFormat = bindClass "android.graphics.PixelFormat"
    local Gravity = bindClass "android.view.Gravity"

    self.windowLayoutParams = WindowManager.LayoutParams()
    self.windowLayoutParams.format = PixelFormat.RGBA_8888
    self.windowLayoutParams.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
    self.windowLayoutParams.gravity = Gravity.LEFT | Gravity.TOP
    local metrics = context.getResources().getDisplayMetrics()
    self.windowLayoutParams.x = math.floor(metrics.widthPixels / 1.4)
    self.windowLayoutParams.y = math.floor(metrics.heightPixels / 5)
    self.windowLayoutParams.width = -2
    self.windowLayoutParams.height = -2

    self.old_print = _G.print
    self.old_onError = _G.onError
    -- 缓冲必须建在**实例**上。类表里的 `prints = {}` 是所有实例共享的 ——
    -- 一张页面关掉再开另一张,新浮窗会继承旧页面的输出,看着像"日志串台"。
    self.prints = {}

    -- 接管全局 print:所有 print 输出都汇入调试浮窗缓冲。
    -- sendMsg 仅用于落盘 luaforge.log;宿主在 debuggerActive 期间不会再在屏幕弹 Toast。
    _G.print = function (...)
      local n = select("#", ...)
      local buf = ""
      for i = 1, n do
        buf = buf .. tostring((select(i, ...)))
        if i < n then
          buf = buf .. "    "
        end
      end
      self:addPrint(buf)
      pcall(function ()
        context.sendMsg(buf)
      end)
    end

    -- 仅接管全局 onError(LuaActivity.sendError 会调用它);不改写全局 error()
    _G.onError = function (...)
      local parts = {}
      for i = 1, select("#", ...) do
        parts[i] = tostring((select(i, ...)))
      end
      self:addPrint(table.concat(parts, "\t\t"))
      pcall(function ()
        self:setTextMode(self.ICON_MODE_ERROR)
      end)
      if self.old_onError then
        pcall(self.old_onError, ...)
      end
    end

    -- 告知宿主:调试浮窗已接管 print / onError,抑制旧的屏幕 Toast 回显
    pcall(function ()
      context.setDebuggerActive(true)
    end)
  end,

  destroy = function (self)
    if self.old_print then
      _G.print = self.old_print
      self.old_print = nil
    end
    if self.old_onError then
      _G.onError = self.old_onError
      self.old_onError = nil
    end
    pcall(function ()
      if self.context then
        self.context.setDebuggerActive(false)
      end
    end)
    pcall(function ()
      self:removeFloatWindow()
    end)
    self.context = nil
    self.windowLayoutParams = nil
    self.popup = nil
  end,

  setTextMode = function (self, mode)
    local color, content
    if mode == self.ICON_MODE_ERROR then
      color = PILL_COLOR_ERROR
      content = "Erroring"
    elseif mode == self.ICON_MODE_INFO then
      color = themeColor("colorPrimary", DEFAULT_PRIMARY)
      content = "Console"
    else
      error("The icon mode is not exist")
    end
    -- 底色放在圆角卡片上、文字区透明,保证圆角裁剪生效且配色随模式切换
    if self.floatLayout then
      pcall(function ()
        self.floatLayout.setCardBackgroundColor(color)
      end)
    end
    if self.textView then
      self.textView.text = content
    end
  end,

  showFloatWindow = function (self)
    local MaterialCardView = bindClass "com.google.android.material.card.MaterialCardView"
    local Gravity = bindClass "android.view.Gravity"
    local density = self.context.getResources().getDisplayMetrics().density
    local radiusPx = CORNER_RADIUS_DP * density

    local floatLayout = MaterialCardView(self.context)
    -- 一律用 setter 方法(而非字段赋值),避免 luajava "... is not a field" 抛错
    pcall(function () floatLayout.setRadius(radiusPx) end)
    pcall(function () floatLayout.setCardElevation(4 * density) end)
    pcall(function () floatLayout.setStrokeWidth(0) end)
    self.floatLayout = floatLayout

    local textView = newInstance("androidx.appcompat.widget.AppCompatTextView", self.context)
    -- 紧凑胶囊:内边距对齐文字高度,避免浮球远大于文字。
    -- 一律用 setter 方法而非字段赋值:luajava 的属性赋值在既无 setter、
    -- 又无同名字段时(如 isSingleLine)会抛 "... is not a field" 并使整段注入失败。
    local padH = math.floor(14 * density)
    local padV = math.floor(6 * density)
    textView.setPadding(padH, padV, padH, padV)
    pcall(function () textView.setTextSize(12) end)
    pcall(function () textView.setSingleLine(true) end)
    pcall(function () textView.setGravity(Gravity.CENTER) end)
    pcall(function () textView.setTextColor(themeColor("colorBackground", 0xFFFFFFFF)) end)
    pcall(function () textView.setBackgroundColor(0) end)
    floatLayout.addView(textView)

    self.textView = textView
    self:setTextMode(self.ICON_MODE_INFO)

    -- 挂到运行界面自身的 DecorView,而不是 WindowManager 的系统级悬浮窗。
    -- 之前用 TYPE_APPLICATION_OVERLAY 时,浮窗独立于运行界面生命周期:
    -- 返回编辑器后仍残留(要等 LuaActivity.onDestroy 才清),且会浮现在其他应用之上。
    -- 挂 DecorView 后浮窗属于运行界面窗口的一部分:切到编辑器/其他应用时随窗口隐藏,
    -- 运行界面销毁时随窗口一并移除,满足「仅在本项目运行界面显示」。
    local lp = bindClass("android.widget.FrameLayout").LayoutParams(-2, -2)
    lp.leftMargin = math.floor(self.windowLayoutParams.x)
    lp.topMargin = math.floor(self.windowLayoutParams.y)
    self.decorView = self.context.getWindow().getDecorView()
    self.decorView.addView(floatLayout, lp)
    local startX, startY, wmX, wmY

    floatLayout.setOnTouchListener {
      onTouch = function (v, event)
        local action = event.getAction()
        if action == 0 then
          startX = event.getRawX()
          startY = event.getRawY()
          wmX = self.windowLayoutParams.x
          wmY = self.windowLayoutParams.y
        elseif action == 2 then
          self.windowLayoutParams.x = wmX + (event.getRawX() - startX)
          self.windowLayoutParams.y = wmY + (event.getRawY() - startY)
          local params = self.floatLayout and self.floatLayout.getLayoutParams()
          if params then
            params.leftMargin = math.floor(self.windowLayoutParams.x)
            params.topMargin = math.floor(self.windowLayoutParams.y)
            self.floatLayout.setLayoutParams(params)
          end
        end
        return false
      end
    }

    floatLayout.setOnClickListener {
      onClick = function (view)
        if self.popup then
          pcall(function () self.popup.show() end)
          return
        end

        -- 首选 appcompat 的 PopupMenu(主题合适时观感最好)。
        -- 但 LuaActivity 没在 manifest 里声明主题,系统默认主题不含 AppCompat
        -- 属性,inflate `abc_popup_menu_item_layout` 会失败 —— 所以整段 pcall,
        -- 失败就换纯代码菜单(见 showCodeMenu 的注释)。
        local ok = pcall(function ()
          local popup = newInstance("androidx.appcompat.widget.PopupMenu", self.context, view)
          local menu = popup.getMenu()
          local GROUP_ID = 0
          menu.add(GROUP_ID, PRINTS_ID, 0, "Show prints").onMenuItemClick = function ()
            self:showPrints()
          end
          menu.add(GROUP_ID, VARIABLES_ID, 1, "Show variables").onMenuItemClick = function ()
            self:showVariables()
          end
          roundPopup(popup, radiusPx)
          popup.show()
          self.popup = popup
        end)

        if not ok then
          self.popup = showCodeMenu(view, { "Show prints", "Show variables" },
            function (position)
              if position == 0 then
                self:showPrints()
              else
                self:showVariables()
              end
            end)
        end
      end
    }

    return self
  end,

  showPrints = function (self)
    self:setTextMode(self.ICON_MODE_INFO)

    local context = self.context
    local dialog = showSthWithDialog(context, "Prints", self.prints)

    local positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
    positive.setText("Clear")
    positive.setOnClickListener {
      onClick = function (v)
        self.prints = {}
        dialog.dismiss()
      end
    }

    pcall(function () dialog.getListView().setSelection(#self.prints) end)
  end,

  showVariables = function (self)
    local type, tostring, utf8_len = type, tostring, utf8.len
    local variables = {}

    for _k, v in pairs(_ENV) do
      local _type = type(v)
      local spanned = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
      local spannable = SpannableString(_type .. " " .. tostring(v))
      spannable.setSpan(ForegroundColorSpan(VARIABLE_TYPE_COLOUR), 0, utf8_len(_type), spanned)
      spannable.setSpan(StyleSpan(Typeface.BOLD), 0, utf8_len(_type), spanned)
      variables[#variables + 1] = spannable
    end

    showSthWithDialog(self.context, "Variables", variables)
  end,

  --- 追加一条输出到缓冲,必要时批量裁剪。
  --
  -- 原来的实现是"每条判断一次,超了就 remove 第 1 条"。`table.remove(t, 1)`
  -- 要把后面 1999 个元素整体前移 —— 高频 print 时这条路径会成为瓶颈,
  -- 而且它发生在每次 print 上。现在攒到超限再一次性裁剪:
  -- 用 `table.move` 一次搬完(C 层 memmove 语义),尾部置 nil 让 GC 回收。
  addPrint = function (self, s)
    local prints = self.prints
    local n = #prints + 1
    prints[n] = s

    if n > MAX_PRINTS then
      -- 一次性裁到 TRIM_TO:批量裁剪把 O(n) 摊薄到很多条记录上
      local drop = n - TRIM_TO
      table.move(prints, drop + 1, n, 1)
      for i = n - drop + 1, n do
        prints[i] = nil
      end
    end
  end,

  removeFloatWindow = function (self)
    local view = self.floatLayout
    if view then
      pcall(function () view.setOnTouchListener(nil) end)
      pcall(function () view.setOnClickListener(nil) end)

      local parent = view.getParent()
      if parent then
        parent.removeView(view)
      end
      self.decorView = nil

      self.floatLayout = nil
      self.textView = nil

      if self.popup then
        pcall(function () self.popup.dismiss() end)
        self.popup = nil
      end
    end
  end
}

return Debugger

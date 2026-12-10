local bindClass = luajava.bindClass

local function importClass(fullName)
  local shortName = fullName:match("[%w_]+$")
  _G[shortName] = bindClass(fullName)
end

local classNames = {
  "androidx.appcompat.widget.AppCompatButton",
  "androidx.appcompat.widget.AppCompatEditText",
  "androidx.appcompat.widget.AppCompatTextView",
  "androidx.appcompat.widget.AppCompatImageView",
  "androidx.appcompat.widget.AppCompatCheckBox",
  "androidx.appcompat.widget.AppCompatRadioButton",
  "androidx.appcompat.widget.AppCompatSpinner",
  "androidx.appcompat.widget.AppCompatSeekBar",
  "androidx.appcompat.widget.AppCompatAutoCompleteTextView",
  "androidx.appcompat.widget.AppCompatMultiAutoCompleteTextView",
  "androidx.appcompat.widget.Toolbar",
  "com.google.android.material.button.MaterialButton",
  "com.google.android.material.card.MaterialCardView",
  "com.google.android.material.textfield.TextInputLayout",
  "com.google.android.material.textfield.TextInputEditText",
  "com.google.android.material.textview.MaterialTextView",
  "com.google.android.material.chip.Chip",
  "com.google.android.material.chip.ChipGroup",
  "com.google.android.material.bottomnavigation.BottomNavigationView",
  "com.google.android.material.navigation.NavigationView",
  "com.google.android.material.tabs.TabLayout",
  "com.google.android.material.progressindicator.LinearProgressIndicator",
  "com.google.android.material.progressindicator.CircularProgressIndicator",
  "com.google.android.material.switchmaterial.SwitchMaterial",
  "com.google.android.material.materialswitch.MaterialSwitch",
  "com.google.android.material.slider.Slider",
  "com.google.android.material.floatingactionbutton.FloatingActionButton",
  "com.google.android.material.appbar.AppBarLayout",
  "com.google.android.material.appbar.CollapsingToolbarLayout",
  "androidx.appcompat.widget.ContentFrameLayout",
  "com.google.android.material.loadingindicator.LoadingIndicator",
  "com.google.android.material.appbar.MaterialToolbar",
  "androidx.constraintlayout.widget.ConstraintLayout",
  "androidx.coordinatorlayout.widget.CoordinatorLayout",
  "androidx.drawerlayout.widget.DrawerLayout",
  "androidx.gridlayout.widget.GridLayout",
  "androidx.recyclerview.widget.RecyclerView",
  "androidx.swiperefreshlayout.widget.SwipeRefreshLayout",
  "androidx.slidingpanelayout.widget.SlidingPaneLayout",
  "androidx.viewpager2.widget.ViewPager2",
  "androidx.core.widget.NestedScrollView",
  "androidx.fragment.app.FragmentContainerView",
  "com.google.android.material.radiobutton.MaterialRadioButton",
  "com.google.android.material.checkbox.MaterialCheckBox",
  "androidx.appcompat.widget.SearchView",
  "androidx.appcompat.widget.LinearLayoutCompat",
  "com.google.android.material.button.MaterialButtonToggleGroup",
  "com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton",
  "com.google.android.material.bottomappbar.BottomAppBar",
  "com.google.android.material.divider.MaterialDivider",
  "com.google.android.material.datepicker.MaterialDatePicker",
  "com.google.android.material.timepicker.MaterialTimePicker",
  "com.google.android.material.slider.RangeSlider",
  "androidx.constraintlayout.widget.Barrier",
  "androidx.constraintlayout.widget.Guideline",
  "androidx.constraintlayout.widget.Group",
  "androidx.constraintlayout.widget.Placeholder",
  "androidx.cardview.widget.CardView",
  "android.widget.PullingLayout",
  "android.widget.HorizontalListView",
  "android.widget.PageView",
  "android.widget.PageLayout",
  "android.widget.ExListView",
  "android.widget.FloatButton",
  "android.widget.DrawerLayout",
  "android.widget.CircleImageView",
  "android.widget.AnalogClock",
  "android.widget.AutoCompleteTextView",
  "android.widget.Button",
  "android.widget.CalendarView",
  "android.widget.CheckBox",
  "android.widget.Chronometer",
  "android.widget.CompoundButton",
  "android.widget.DatePicker",
  "android.widget.EditText",
  "android.widget.ExpandableListView",
  "android.widget.FrameLayout",
  "android.widget.GridLayout",
  "android.widget.GridView",
  "android.widget.HorizontalScrollView",
  "android.widget.ImageView",
  "android.widget.LinearLayout",
  "android.widget.ListPopupWindow",
  "android.widget.ListView",
  "android.widget.MediaController",
  "android.widget.MultiAutoCompleteTextView",
  "android.widget.NumberPicker",
  "android.widget.PopupMenu",
  "android.widget.PopupWindow",
  "android.widget.ProgressBar",
  "android.widget.QuickContactBadge",
  "android.widget.RadioButton",
  "android.widget.RadioGroup",
  "android.widget.RelativeLayout",
  "android.widget.RemoteViews",
  "android.widget.ScrollView",
  "android.widget.SeekBar",
  "android.widget.Space",
  "android.widget.Spinner",
  "android.widget.StackView",
  "android.widget.Switch",
  "android.widget.TabHost",
  "android.widget.TabWidget",
  "android.widget.TableLayout",
  "android.widget.TableRow",
  "android.widget.TextClock",
  "android.widget.TextView",
  "android.widget.TimePicker",
  "android.widget.Toast",
  "android.widget.Toolbar",
  "android.widget.VideoView",
  -- WebView 用运行时自己的 LuaWebView:它继承 android.webkit.WebView,
  -- 额外支持 Lua 侧的 js 桥与下载拦截。布局里写 WebView 即指向它。
  "com.androlua.LuaWebView",
  "android.widget.ViewAnimator",
  "android.widget.ViewFlipper",
  "android.widget.ViewSwitcher",
  "android.widget.ZoomButton",
  "android.widget.ZoomControls",
  "android.view.View",
  "com.google.android.material.floatingtoolbar.FloatingToolbarLayout",
  "com.google.android.material.button.MaterialButtonGroup",
  "com.google.android.material.search.SearchBar",
  "com.luaforge.studio.widget.textfield.MaterialTextField",
  -- 布局助手运行在 IDE 内部(app 模块),可直接用 IDE 自己的预览控件
  "com.luaforge.studio.ui.components.MarkdownView"
}

-- 逐个绑定,**单个失败不能中断整体**。
--
-- 旧实现直接 importClass(v):只要有一个类在当前 APK 里不存在
-- (依赖升级删了某个控件、或类被 R8 裁剪),整个 classes.lua 就在那一行
-- 报错中断 —— 后面所有控件都注册不上,布局助手直接起不来。
-- 这正是"已删除的控件或不支持的控件"的崩溃机制。
--
-- 现在改为 pcall 包裹并汇总缺失项:能用的照常注册,缺失的记录到
-- _G.__lfMissingClasses 供诊断(布局助手的错误日志会写出来)。
_G.__lfMissingClasses = {}
for _, v in ipairs(classNames) do
  local ok, err = pcall(importClass, v)
  if not ok then
    table.insert(_G.__lfMissingClasses, v)
    print("[classes] 控件类不可用,已跳过: " .. tostring(v) .. " (" .. tostring(err) .. ")")
  end
end

-- 别名:布局里写 WebView 时指向运行时的 LuaWebView。
-- 不直接改 importClass 的短名推导,是因为短名规则取全限定名的最后一段,
-- 对 LuaWebView 只能得到 LuaWebView;而用户与文档里都用 WebView 这个通用名。
if LuaWebView ~= nil then _G.WebView = LuaWebView end

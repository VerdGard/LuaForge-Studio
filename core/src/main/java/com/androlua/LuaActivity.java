package com.androlua;

import android.annotation.SuppressLint;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.app.Fragment;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.res.AssetManager;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Message;
import android.os.StrictMode;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.ContextMenu;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewGroup.LayoutParams;
import android.view.WindowManager;
import android.view.LayoutInflater;
import android.widget.ArrayListAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.annotation.RequiresApi;
import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.luajava.JavaFunction;
import com.luajava.LuaException;
import com.luajava.LuaObject;
import com.luajava.LuaState;
import com.luajava.LuaStateFactory;

import com.luaforge.studio.core.R;
import com.luaforge.studio.utils.RuntimeLog;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import dalvik.system.DexClassLoader;

public class LuaActivity extends AppCompatActivity
    implements LuaBroadcastReceiver.OnReceiveListener, LuaContext {

  private static final String ARG = "arg";
  private static final String DATA = "data";
  private static final String NAME = "name";
  private static final ArrayList<String> prjCache = new ArrayList<String>();
  private String luaDir;
  private Handler handler;
  private TextView status;
  private String luaCpath;
  private LuaDexLoader mLuaDexLoader;
  private int mWidth;
  private int mHeight;
  private ListView list;
  private ArrayListAdapter<String> adapter;
  /**
   * 日志面板上限:status(TextView)/adapter(ListView)在每次 print 时追加。
   * 注入调试浮窗后 print 会高频调用,不设上限会持续膨胀并触发超长文本重排。
   */
  private static final int MAX_LOG_LINES = 2000;
  /** Toast 汇总文本上限:长时间高频 print 时会不断 append,需防无限增长。 */
  private static final int MAX_TOAST_CHARS = 128 * 1024;
  private LuaState L;
  private String luaPath;
  private final StringBuilder toastbuilder = new StringBuilder();
  private Boolean isCreate = false;
  private Toast toast;
  private LinearLayout layout;
  private boolean isSetViewed;
  private long lastShow;

  /**
   * Toast 合并刷新挂起标记。
   *
   * 高频 print(循环里打日志、每帧打日志)下,原实现每条都会 setText + show,
   * 一秒几十条就是几十次布局与绘制 —— 这是"编辑器内运行明显比构建包卡"的
   * 核心原因:编辑器内运行读的是项目 settings.json,debugmode 默认 true;
   * 而构建包选 Release 时 debugmode 被覆盖成 false,print 根本不进这条路径。
   */
  private boolean toastRefreshPending;
  private Menu optionsMenu;
  private LuaObject mOnKeyDown;
  private LuaObject mOnKeyUp;
  private LuaObject mOnKeyLongPress;
  private LuaObject mOnTouchEvent;
  private LuaObject mOnActivityReenter;
  private String localDir;

  private String odexDir;

  private String libDir;

  private String luaExtDir;

  private LuaBroadcastReceiver mReceiver;

  private String luaLpath;

  private String luaMdDir;

  private boolean isUpdata;

  private boolean mDebug = true;

  /**
   * 调试浮窗是否已接管 print/onError。
   * 由注入脚本(assets/debugger.lua)通过 setDebuggerActive(true/false) 置位:
   * 为 true 时 print 输出只进浮窗,不再在屏幕回显 Toast(避免同一份信息重复展示)。
   */
  private boolean debuggerActive = false;
  /**
   * 错误下发重入守卫:onError 回调自身再次报错时,runFunc 会再次调用 sendError,
   * 若不加锁会无限递归直至 StackOverflowError,把整个进程(含编辑器)带崩。
   */
  private boolean inSendError = false;
  private LuaResources mResources;
  private final ArrayList<LuaGcable> gclist = new ArrayList<LuaGcable>();
  private String pageName = "main";
  /**
   * 运行中的页面实例表。
   *
   * <p>原实现是 {@code HashMap<pageName, LuaActivity>},有两个真实故障:
   * <ol>
   *   <li><b>同名页面互相覆盖</b>:两个项目各自运行 {@code main.lua} 时 pageName
   *       都是 {@code "main"},后注册的把前面那个从表里挤掉 —— 先跑的那个页面
   *       从此不可见(MCP 按 luaDir 找不到它,stop_project 也停不掉)。</li>
   *   <li><b>销毁时误删别人</b>:{@code onDestroy} 无条件
   *       {@code remove(pageName)},被挤掉的那个实例销毁时,会把**当前**占着该
   *       名字的新实例从表里删掉,于是新页面明明还在跑,表里却是空的。</li>
   * </ol>
   *
   * <p>改为按**对象身份**登记(允许同名共存),按名字查询时取最近注册的那个,
   * 销毁时只移除自己。表本身用 CopyOnWriteArrayList:读多写极少,且所有
   * 迭代都要在持锁外进行,避免回调里再进锁造成死锁。
   */
  private static final java.util.List<LuaActivity> sRunningActivities =
      new java.util.concurrent.CopyOnWriteArrayList<LuaActivity>();
  private LuaObject mOnKeyShortcut;

  /**
   * IDE 调试会话钩子。core 定义、IDE(app 模块)安装;
   * 打包产物不安装 -> 列表为空,入口零开销。
   *
   * <p>可安装多个(防火墙 / 调试浮窗等),按安装顺序依次回调。
   */
  private static final java.util.List<LuaSessionHook> sSessionHooks =
      new java.util.concurrent.CopyOnWriteArrayList<LuaSessionHook>();

  /** 由 IDE 在启动时安装(传 null 卸载全部)。覆盖既有钩子。 */
  public static void setSessionHook(LuaSessionHook hook) {
    sSessionHooks.clear();
    if (hook != null) sSessionHooks.add(hook);
  }

  /** 追加一个会话钩子(如调试浮窗),与既有钩子共存。 */
  public static void addSessionHook(LuaSessionHook hook) {
    if (hook != null && !sSessionHooks.contains(hook)) sSessionHooks.add(hook);
  }

  /** 移除一个会话钩子。 */
  public static void removeSessionHook(LuaSessionHook hook) {
    sSessionHooks.remove(hook);
  }

  private static byte[] readAll(InputStream input) throws IOException {
    ByteArrayOutputStream output = new ByteArrayOutputStream(4096);
    byte[] buffer = new byte[4096];
    int n = 0;
    while (-1 != (n = input.read(buffer))) {
      output.write(buffer, 0, n);
    }
    byte[] ret = output.toByteArray();
    output.close();
    return ret;
  }

  @Override
  public ArrayList<ClassLoader> getClassLoaders() {
    return mLuaDexLoader.getClassLoaders();
  }

  public HashMap<String, String> getLibrarys() {
    return mLuaDexLoader.getLibrarys();
  }

  @Override
  public void onCreate(Bundle savedInstanceState) {

    StrictMode.ThreadPolicy policy = new StrictMode.ThreadPolicy.Builder().permitAll().build();
    StrictMode.setThreadPolicy(policy);

    super.onCreate(null);

    WindowManager wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
    DisplayMetrics outMetrics = new DisplayMetrics();
    wm.getDefaultDisplay().getMetrics(outMetrics);
    mWidth = outMetrics.widthPixels;
    mHeight = outMetrics.heightPixels;

    layout = new LinearLayout(this);
    ScrollView scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    status = new TextView(this);

    status.setTextColor(Color.BLACK);
    scroll.addView(status, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    status.setText("");
    status.setTextIsSelectable(true);
    list = new ListView(this);
    list.setFastScrollEnabled(true);
    adapter =
        new ArrayListAdapter<String>(this, android.R.layout.simple_list_item_1) {
          @Override
          public View getView(int position, View convertView, ViewGroup parent) {
            TextView view = (TextView) super.getView(position, convertView, parent);
            if (convertView == null) view.setTextIsSelectable(true);
            return view;
          }
        };
    list.setAdapter(adapter);
    layout.addView(list, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

    // 定义文件夹
    LuaApplication app = (LuaApplication) getApplication();
    if (app.getClass() != LuaApplication.class) {
      while (true) {
        if (app.getClass() == LuaApplication.class) break;
      }
    }
    localDir = app.getLocalDir();
    odexDir = app.getOdexDir();
    libDir = app.getLibDir();
    luaMdDir = app.getMdDir();
    luaCpath = app.getLuaCpath();
    luaDir = localDir;
    luaLpath = app.getLuaLpath();
    luaExtDir = app.getLuaExtDir();

    handler = new MainHandler();

    try {
      status.setText("");
      adapter.clear();
      Intent intent = getIntent();
      Object[] arg = (Object[]) intent.getSerializableExtra(ARG);
      if (arg == null) arg = new Object[0];

      luaPath = getLuaPath();
      pageName = new File(luaPath).getName();
      int idx = pageName.lastIndexOf(".");
      if (idx > 0) pageName = pageName.substring(0, idx);

      luaLpath =
          (luaDir + "/?.lua;" + luaDir + "/lua/?.lua;" + luaDir + "/?/settings.json;") + luaLpath;
      initLua();

      mLuaDexLoader = new LuaDexLoader(this);
      mLuaDexLoader.loadLibs();

      // Lua 侧 Jetpack Compose 桥(随 core 内置)。
      registerComposeBridge();

      // IDE 会话钩子:防火墙注入、调试浮窗注入等。
      // 放在 loadLibs() 之后:确保 libs/*.dex、原生库(如 lfs)已就位后再包装写入入口。
      // 产物未安装钩子 -> 列表为空,直接跳过,零开销。
      // 工具型启动(布局助手等)经 debugger_disable 抑制,不进调试浮窗会话。
      boolean toolLaunch = getIntent().getBooleanExtra("debugger_disable", false);
      for (LuaSessionHook hook : sSessionHooks) {
        try {
          hook.onSessionStart(L, luaDir, luaPath, mDebug, toolLaunch);
        } catch (Throwable ignored) {
          // 钩子异常不能阻断页面启动
        }
      }
      registerRunning();
      doFile(luaPath, arg);
      isCreate = true;
      if (!pageName.equals("main")) runFunc("main", arg);
      runFunc(pageName, arg);
      runFunc("onCreate", savedInstanceState);
      if (!isSetViewed) {
        TypedArray array =
            getTheme()
                .obtainStyledAttributes(
                    new int[] {
                      android.R.attr.colorBackground,
                      android.R.attr.textColorPrimary,
                      android.R.attr.textColorHighlightInverse,
                    });
        int backgroundColor = array.getColor(0, 0xFF00FF);
        int textColor = array.getColor(1, 0xFF00FF);
        array.recycle();
        status.setTextColor(textColor);
        layout.setBackgroundColor(backgroundColor);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
          WindowCompat.setDecorFitsSystemWindows(getWindow(), false);

          boolean isLightBg = ColorUtils.calculateLuminance(backgroundColor) > 0.5;
          WindowInsetsControllerCompat controller =
              WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());

          if (controller != null) {
            controller.setAppearanceLightStatusBars(isLightBg);
            controller.setAppearanceLightNavigationBars(isLightBg);
          }

          ViewCompat.setOnApplyWindowInsetsListener(
              layout,
              (v, insets) -> {
                Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
                v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
                return insets;
              });
        }

        setContentView(layout);
      }
    } catch (Exception e) {
      sendMsg(e.getMessage());
      setContentView(layout);
      return;
    }

    mOnKeyShortcut = L.getLuaObject("onKeyShortcut");
    if (mOnKeyShortcut.isNil()) mOnKeyShortcut = null;
    mOnKeyDown = L.getLuaObject("onKeyDown");
    if (mOnKeyDown.isNil()) mOnKeyDown = null;
    mOnKeyUp = L.getLuaObject("onKeyUp");
    if (mOnKeyUp.isNil()) mOnKeyUp = null;
    mOnKeyLongPress = L.getLuaObject("onKeyLongPress");
    if (mOnKeyLongPress.isNil()) mOnKeyLongPress = null;
    mOnTouchEvent = L.getLuaObject("onTouchEvent");
    if (mOnTouchEvent.isNil()) mOnTouchEvent = null;
    LuaObject onActivityReenter = L.getLuaObject("onActivityReenter");
    if (onActivityReenter.isFunction()) {
        mOnActivityReenter = onActivityReenter;
      } else {
        mOnActivityReenter = null;
    }

    // 注册新的返回手势回调（Android 13+ 推荐）
    getOnBackPressedDispatcher()
        .addCallback(
            this,
            new androidx.activity.OnBackPressedCallback(true) {
              @Override
              public void handleOnBackPressed() {
                Object ret = runFunc("onBackPressed");
                if (ret != null && ret.getClass() == Boolean.class && (Boolean) ret) {
                  // Lua 返回 true，拦截返回事件
                  return;
                }
                // 否则执行默认返回行为
                setEnabled(false);
                getOnBackPressedDispatcher().onBackPressed();
                setEnabled(true);
              }
            });

    LuaObject onAccessibilityEvent = L.getLuaObject("onAccessibilityEvent");
    if (onAccessibilityEvent.isFunction())
      LuaAccessibilityService.onAccessibilityEvent = onAccessibilityEvent.getFunction();
  }

  public void setFragment(Fragment fragment) {
    isSetViewed = true;
    setContentView(new View(this));
    getFragmentManager().beginTransaction().replace(android.R.id.content, fragment).commit();
  }

  @Override
  public boolean onKeyShortcut(int keyCode, KeyEvent event) {
    if (mOnKeyShortcut != null) {
      try {
        Object ret = mOnKeyShortcut.call(keyCode, event);
        if (ret != null && ret.getClass() == Boolean.class && (Boolean) ret) return true;
      } catch (LuaException e) {
        sendError("onKeyShortcut", e);
      } catch (Throwable t) {
        // state 已关闭时 LuaObject/LuaState 会抛 IllegalStateException。
        // 本方法由 Android 框架在主线程回调,异常逃出去会沿
        // ViewRootImpl/Handler.dispatchMessage 直接终结进程。
        sendError("onKeyShortcut", t);
      }
    }
    return super.onKeyShortcut(keyCode, event);
  }

  @Override
  public void regGc(LuaGcable obj) {
    gclist.add(obj);
  }

  public long test(String src, int n) {
    long t = System.currentTimeMillis();
    for (int i = 0; i < n; i++) {
      L.LdoString(src);
    }
    return System.currentTimeMillis() - t;
  }

  public void initMain() {
    prjCache.add(getLocalDir());
  }

  public String getLuaPath() {
    Intent intent = getIntent();
    Uri uri = intent.getData();
    String path = null;
    if (uri == null) return null;

    path = uri.getPath();
    if (!new File(path).exists() && new File(getLuaPath(path)).exists()) path = getLuaPath(path);

    luaPath = path;
    File f = new File(path);

    luaDir = new File(luaPath).getParent();
    if (f.getName().equals("main.lua") && new File(luaDir, "settings.json").exists()) {
      if (!prjCache.contains(luaDir)) prjCache.add(luaDir);
    } else {
      String parent = luaDir;
      while (parent != null) {
        if (prjCache.contains(parent)) {
          luaDir = parent;
          break;
        } else {
          if (new File(parent, "main.lua").exists() && new File(parent, "settings.json").exists()) {
            luaDir = parent;
            if (!prjCache.contains(luaDir)) prjCache.add(luaDir);
            break;
          }
        }
        parent = new File(parent).getParent();
      }
    }
    return path;
  }

  public String getQuery(String name) {
    Uri uri = getIntent().getData();
    if (uri == null) return null;
    return uri.getQueryParameter(name);
  }

  public Object getArg(int idx) {
    Object[] arg = (Object[]) getIntent().getSerializableExtra(ARG);
    if (arg == null || arg.length >= idx) return null;
    return arg[idx];
  }

  @Override
  public String getLuaPath(String path) {
    return new File(getLuaDir(), path).getAbsolutePath();
  }

  @Override
  public String getLuaPath(String dir, String name) {
    return new File(getLuaDir(dir), name).getAbsolutePath();
  }

  @Override
  public String getLuaExtPath(String path) {
    return new File(getLuaExtDir(), path).getAbsolutePath();
  }

  @Override
  public String getLuaExtPath(String dir, String name) {
    return new File(getLuaExtDir(dir), name).getAbsolutePath();
  }

  @Override
  public String getLuaLpath() {
    return luaLpath;
  }

  @Override
  public String getLuaCpath() {
    return luaCpath;
  }

  @Override
  public Context getContext() {
    return this;
  }

  @Override
  public LuaState getLuaState() {
    return L;
  }

  public View getDecorView() {
    return getWindow().getDecorView();
  }

  public String getLocalDir() {
    return localDir;
  }

  @Override
  public String getLuaExtDir() {
    return luaExtDir;
  }

  @Override
  public void setLuaExtDir(String dir) {
    if (Environment.getExternalStorageState().equals(Environment.MEDIA_MOUNTED)) {
      String sdDir = Environment.getExternalStorageDirectory().getAbsolutePath();
      luaExtDir = new File(sdDir, dir).getAbsolutePath();
    } else {
      File[] fs = new File("/storage").listFiles();
      for (File f : fs) {
        String[] ls = f.list();
        if (ls == null) continue;
        if (ls.length > 5) luaExtDir = new File(f, dir).getAbsolutePath();
      }
      if (luaExtDir == null) luaExtDir = getDir(dir, Context.MODE_PRIVATE).getAbsolutePath();
    }
    File d = new File(luaExtDir);
    if (!d.exists()) d.mkdirs();
  }

  @Override
  public String getLuaExtDir(String name) {
    File dir = new File(getLuaExtDir(), name);
    if (!dir.exists()) if (!dir.mkdirs()) return null;
    return dir.getAbsolutePath();
  }

  @Override
  public String getLuaDir() {
    return luaDir;
  }

  public void setLuaDir(String dir) {
    luaDir = dir;
  }

  @Override
  public String getLuaDir(String name) {
    File dir = new File(luaDir + "/" + name);
    if (!dir.exists()) if (!dir.mkdirs()) return null;
    return dir.getAbsolutePath();
  }

  public DexClassLoader loadApp(String path) throws LuaException {
    return mLuaDexLoader.loadApp(path);
  }

  public DexClassLoader loadDex(String path) throws LuaException {
    return mLuaDexLoader.loadDex(path);
  }

  public void loadResources(String path) {
    mLuaDexLoader.loadResources(path);
  }

  @Override
  public AssetManager getAssets() {
    if (mLuaDexLoader != null && mLuaDexLoader.getAssets() != null)
      return mLuaDexLoader.getAssets();
    return super.getAssets();
  }

  public LuaResources getLuaResources() {
    Resources superRes = super.getResources();
    if (mLuaDexLoader != null && mLuaDexLoader.getResources() != null)
      superRes = mLuaDexLoader.getResources();
    mResources =
        new LuaResources(getAssets(), superRes.getDisplayMetrics(), superRes.getConfiguration());
    mResources.setSuperResources(superRes);
    return mResources;
  }

  public Resources getSuperResources() {
    return super.getResources();
  }

  @Override
  public Resources getResources() {
    if (mLuaDexLoader != null && mLuaDexLoader.getResources() != null)
      return mLuaDexLoader.getResources();
    if (mResources != null) return mResources;
    return super.getResources();
  }

  public Object loadLib(String name) throws LuaException {
    int i = name.indexOf(".");
    String fn = name;
    if (i > 0) fn = name.substring(0, i);
    File f = new File(libDir + "/lib" + fn + ".so");
    if (!f.exists()) {
      File src = resolveLibSource(fn);
      if (src == null) throw new LuaException("can not find lib " + name);
      LuaUtil.copyFile(src.getAbsolutePath(), libDir + "/lib" + fn + ".so");
    }
    LuaObject require = L.getLuaObject("require");
    return require.call(name);
  }

  /**
   * 按名查找项目原生库源文件。
   *
   * 依次查 `lib/&lt;abi&gt;/lib&lt;fn&gt;.so`(设备首选 ABI 子目录)与 `lib/lib&lt;fn&gt;.so`(扁平兜底),
   * 与 {@link LuaDexLoader#loadArchLibs()} 的目录约定保持一致 —— 否则经
   * `activity.loadLib("x")` 按名加载时会漏掉 `lib/&lt;abi&gt;/` 下的库。
   *
   * @return 命中的源文件;都没有则返回 null。
   */
  private File resolveLibSource(String fn) {
    String abi = Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "";
    File abiLib = new File(luaDir + "/lib/" + abi + "/lib" + fn + ".so");
    if (abiLib.exists()) return abiLib;
    File flat = new File(luaDir + "/lib/lib" + fn + ".so");
    if (flat.exists()) return flat;
    return null;
  }

  public Intent registerReceiver(LuaBroadcastReceiver receiver, IntentFilter filter) {
    return super.registerReceiver(receiver, filter);
  }

  public Intent registerReceiver(LuaBroadcastReceiver.OnReceiveListener ltr, IntentFilter filter) {
    LuaBroadcastReceiver receiver = new LuaBroadcastReceiver(ltr);
    return super.registerReceiver(receiver, filter);
  }

  public Intent registerReceiver(IntentFilter filter) {
    if (mReceiver != null) unregisterReceiver(mReceiver);
    mReceiver = new LuaBroadcastReceiver(this);
    return super.registerReceiver(mReceiver, filter);
  }

  @Override
  public void unregisterReceiver(BroadcastReceiver receiver) {
    try {
      super.unregisterReceiver(receiver);
    } catch (Exception e) {
      Log.i("lua", "unregisterReceiver: " + receiver);
      e.printStackTrace();
    }
  }

  @Override
  public void onReceive(Context context, Intent intent) {
    runFunc("onReceive", context, intent);
  }

  @Override
  public void onContentChanged() {
    super.onContentChanged();
    isSetViewed = true;
  }

  @Override
  protected void onStart() {
    super.onStart();
    runFunc("onStart");
  }

  @Override
  protected void onResume() {
    super.onResume();
    runFunc("onResume");
  }

  @Override
  protected void onPause() {
    super.onPause();
    runFunc("onPause");
  }

  @Override
  protected void onStop() {
    super.onStop();
    runFunc("onStop");
  }

  /**
   * 登记本实例。同名页面可以共存(不同项目各自跑 main.lua 是常见情形),
   * 因此这里不去重,只保证不重复登记同一个对象。
   */
  private void registerRunning() {
    if (!sRunningActivities.contains(this)) {
      sRunningActivities.add(this);
    }
  }

  /** 从运行表移除本实例;只移除自己,不会误删同名的其它页面。 */
  private void unregisterRunning() {
    sRunningActivities.remove(this);
  }

  /**
   * 按 pageName 取运行实例。
   *
   * <p>同名时返回**最近登记**的那个(即后启动的),这与「用户刚点运行」
   * 的直觉一致;需要精确定位请改用 {@link #getActivityByLuaDir(String)}。
   */
  public static LuaActivity getActivity(String name) {
    if (name == null) {
      return null;
    }
    for (int i = sRunningActivities.size() - 1; i >= 0; i--) {
      LuaActivity activity = sRunningActivities.get(i);
      if (name.equals(activity.pageName)) {
        return activity;
      }
    }
    return null;
  }

  public String getPageName() {
    return pageName;
  }

  /**
   * 当前正在运行的页面快照(键为 pageName)。
   *
   * 供 MCP 定位"运行中"的 Lua 环境:global_utils 注册的全局函数只存在于运行中的
   * LuaState 里,不查运行实例就无法调用它们。返回的是快照,避免与生命周期回调并发修改。
   */
  public static Map<String, LuaActivity> getRunningActivities() {
    Map<String, LuaActivity> snapshot = new HashMap<String, LuaActivity>();
    // 正序覆盖写:同名时保留最后登记的那个,与 getActivity 的语义一致
    for (LuaActivity activity : sRunningActivities) {
      snapshot.put(activity.pageName, activity);
    }
    return snapshot;
  }

  /**
   * 按项目目录(luaDir)查找运行中的页面。
   *
   * 同一项目可能同时打开多个页面,此时返回其中一个;调用方可改用 pageName 精确指定。
   */
  public static LuaActivity getActivityByLuaDir(String dir) {
    if (dir == null || dir.isEmpty()) {
      return null;
    }
    String target = new File(dir).getAbsolutePath();
    // 倒序:同一项目开了多个页面时优先返回最后启动的那个
    for (int i = sRunningActivities.size() - 1; i >= 0; i--) {
      LuaActivity activity = sRunningActivities.get(i);
      if (activity.luaDir != null
          && new File(activity.luaDir).getAbsolutePath().equals(target)) {
        return activity;
      }
    }
    return null;
  }

  /**
   * 按项目目录列出**全部**运行实例(同一项目可能开了多个页面)。
   *
   * <p>供需要遍历所有实例的调用方使用,例如按项目批量停止。
   */
  public static java.util.List<LuaActivity> getActivitiesByLuaDir(String dir) {
    java.util.List<LuaActivity> matched = new java.util.ArrayList<LuaActivity>();
    if (dir == null || dir.isEmpty()) {
      return matched;
    }
    String target = new File(dir).getAbsolutePath();
    for (LuaActivity activity : sRunningActivities) {
      if (activity.luaDir != null
          && new File(activity.luaDir).getAbsolutePath().equals(target)) {
        matched.add(activity);
      }
    }
    return matched;
  }

  /**
   * 该实例是否仍在运行表中。
   *
   * <p>按**对象身份**判断,同名页面不会互相混淆 —— 这正是
   * {@link #getActivity(String)} 做不到的:同名时它只能返回其中一个。
   * 供需要"等这个具体实例退出"的调用方(如 MCP 的 stop_project)使用。
   */
  public static boolean isRunningInstance(LuaActivity activity) {
    return activity != null && sRunningActivities.contains(activity);
  }

  @Override
  protected void onDestroy() {
    // IDE 会话钩子:会话结束(移除调试浮窗等现场资源)
    for (LuaSessionHook hook : sSessionHooks) {
      try {
        hook.onSessionEnd(L);
      } catch (Throwable ignored) {
      }
    }
    if (mReceiver != null) unregisterReceiver(mReceiver);

    for (LuaGcable obj : gclist) {
      obj.gc();
    }
    unregisterRunning();
    runFunc("onDestroy");

    if (mLuaDexLoader != null) {
      try {
        mLuaDexLoader.cleanupOldFiles();
      } catch (Exception e) {
        e.printStackTrace();
      }
    }

    super.onDestroy();

    // 关闭 Lua 虚拟机 —— 这一步此前缺失,是**每开一个页面就泄漏一整个 VM** 的根因。
    //
    // 为什么非关不可:newLuaState() 会把自己放进 LuaStateFactory.states 这个
    // **静态 Map**,而这个 Map 一直强引用 wrapper。wrapper 只要有静态引用,
    // finalize() 的兜底路径就永远不会触发,于是 LuaState.finalize 里那句
    // close() 形同虚设 —— native 的 lua_State、它上面的 registry、
    // 以及被 Lua 侧引用的所有 Java 对象(经 javaObjectMap)全都归不了零。
    // 反复打开/关闭项目的表现是 native 内存单调上涨,最终 OOM 而不是 Java 堆崩。
    //
    // 关闭时机:必须在 runFunc("onDestroy") 与 hook.onSessionEnd 之后 ——
    // 它们要用 L 跑脚本收尾;也在 super.onDestroy() 之后,避免基类回调再用 L。
    // 关闭后所有对外入口靠 luaAlive() 拦下,不会踩空指针。
    if (L != null && !L.isClosed()) {
      try {
        L.gc(LuaState.LUA_GCCOLLECT, 1);
        L.close();
      } catch (Throwable t) {
        Log.w("LuaActivity", "关闭 LuaState 失败: " + t.getMessage());
      }
    }
    System.gc();
  }

  @Override
  protected void onRestart() {
    super.onRestart();
    runFunc("onRestart");
  }

  @Override
  protected void onSaveInstanceState(Bundle outState) {
    super.onSaveInstanceState(outState);
    runFunc("onSaveInstanceState", outState);
  }

  @Override
  protected void onRestoreInstanceState(Bundle savedInstanceState) {
    super.onRestoreInstanceState(savedInstanceState);
    runFunc("onRestoreInstanceState", savedInstanceState);
  }

  @Override
  protected void onUserLeaveHint() {
    super.onUserLeaveHint();
    runFunc("onUserLeaveHint");
  }

  @Override
  public void onNightModeChanged(int mode) {
    super.onNightModeChanged(mode);
    runFunc("onNightModeChanged", mode);
  }

  @Override
  protected void onActivityResult(int requestCode, int resultCode, Intent data) {
    if (data != null) {
      String name = data.getStringExtra(NAME);
      if (name != null) {
        Object[] res = (Object[]) data.getSerializableExtra(DATA);
        if (res == null) {
          runFunc("onResult", name);
        } else {
          Object[] arg = new Object[res.length + 1];
          arg[0] = name;
          System.arraycopy(res, 0, arg, 1, res.length);
          Object ret = runFunc("onResult", arg);
          if (ret != null && ret.getClass() == Boolean.class && (Boolean) ret) return;
        }
      }
    }
    runFunc("onActivityResult", requestCode, resultCode, data);
    super.onActivityResult(requestCode, resultCode, data);
  }

  @Override
  public void onRequestPermissionsResult(
      int requestCode, String[] permissions, int[] grantResults) {
    super.onRequestPermissionsResult(requestCode, permissions, grantResults);
    runFunc("onRequestPermissionsResult", requestCode, permissions, grantResults);
  }

  /** 自动申请权限的 requestCode。与 Lua 侧自定义的取不同值,避免结果回调混淆。 */
  public static final int REQUEST_CODE_AUTO_PERMISSIONS = 0x4C46;

  /**
   * 一次性申请 settings.json 里声明、且当前**尚未授予**的运行时权限。
   *
   * <p>三条克制的设计:
   *
   * <ul>
   *   <li><b>只申请未授予的</b>。已授予的再申请会被系统直接回调 granted,但会闪一次
   *       无意义的面板;更重要的是"列表全已授予"时不该调 {@code requestPermissions}——
   *       空数组调用在部分 ROM 上无回调,页面的 onRequestPermissionsResult 就永远不来。
   *   <li><b>只申请运行时权限</b>。{@code INTERNET} 这类 install-time 权限申请不会有面板,
   *       混进来只会干扰判断。
   *   <li><b>任何一步失败都吞掉</b>。权限申请是增强能力,申请不到也要让页面照常跑起来,
   *       脚本自己还有 {@code onRequestPermissionsResult} 可以兜底。
   * </ul>
   *
   * @param declared settings.json 的 {@code user_permission},短名(如
   *     {@code READ_EXTERNAL_STORAGE})或全名都可以
   */
  private void requestDeclaredPermissions(List<?> declared) {
    if (declared == null || declared.isEmpty()) return;
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return;

    try {
      List<String> pending = new ArrayList<>();
      for (Object raw : declared) {
        if (!(raw instanceof String)) continue;
        String name = ((String) raw).trim();
        if (name.isEmpty()) continue;
        // 短名补全成 android.permission.xxx;已经是全名的保持原样
        String full = name.indexOf('.') >= 0 ? name : "android.permission." + name;
        if (!isRuntimePermission(full)) continue;
        if (checkSelfPermission(full) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
          continue;
        }
        if (!pending.contains(full)) pending.add(full);
      }
      if (pending.isEmpty()) return;
      requestPermissions(pending.toArray(new String[0]), REQUEST_CODE_AUTO_PERMISSIONS);
    } catch (Throwable t) {
      // 权限申请失败不能阻断页面启动
      Log.w("LuaActivity", "自动申请权限失败: " + t.getMessage());
    }
  }

  /**
   * 判断权限是否需要运行时申请。
   *
   * <p>判别方式是问系统:"这条权限是否声明了 protectionLevel=dangerous"。比硬编码
   * 一张名单可靠 —— 新版本 Android 增加/调整危险权限时不需要改代码。
   */
  private boolean isRuntimePermission(String permission) {
    try {
      android.content.pm.PermissionInfo info =
          getPackageManager().getPermissionInfo(permission, 0);
      return (info.protectionLevel & android.content.pm.PermissionInfo.PROTECTION_MASK_BASE)
          == android.content.pm.PermissionInfo.PROTECTION_DANGEROUS;
    } catch (Throwable t) {
      // 系统不认识的权限(拼错、或厂商私有)一律跳过
      return false;
    }
  }

  @Override
  public boolean onKeyDown(int keyCode, KeyEvent event) {
    if (mOnKeyDown != null) {
      try {
        Object ret = mOnKeyDown.call(keyCode, event);
        if (ret != null && ret.getClass() == Boolean.class && (Boolean) ret) return true;
      } catch (LuaException e) {
        sendError("onKeyDown", e);
      } catch (Throwable t) {
        sendError("onKeyDown", t);
      }
    }
    return super.onKeyDown(keyCode, event);
  }

  @Override
  public boolean onKeyUp(int keyCode, KeyEvent event) {
    if (mOnKeyUp != null) {
      try {
        Object ret = mOnKeyUp.call(keyCode, event);
        if (ret != null && ret.getClass() == Boolean.class && (Boolean) ret) return true;
      } catch (LuaException e) {
        sendError("onKeyUp", e);
      } catch (Throwable t) {
        sendError("onKeyUp", t);
      }
    }
    return super.onKeyUp(keyCode, event);
  }

  @Override
  public boolean onKeyLongPress(int keyCode, KeyEvent event) {
    if (mOnKeyLongPress != null) {
      try {
        Object ret = mOnKeyLongPress.call(keyCode, event);
        if (ret != null && ret.getClass() == Boolean.class && (Boolean) ret) return true;
      } catch (LuaException e) {
        sendError("onKeyLongPress", e);
      } catch (Throwable t) {
        sendError("onKeyLongPress", t);
      }
    }
    return super.onKeyLongPress(keyCode, event);
  }

  @Override
  public boolean onTouchEvent(MotionEvent event) {
    if (mOnTouchEvent != null) {
      try {
        Object ret = mOnTouchEvent.call(event);
        if (ret != null && ret.getClass() == Boolean.class && (Boolean) ret) return true;
      } catch (LuaException e) {
        sendError("onTouchEvent", e);
      } catch (Throwable t) {
        sendError("onTouchEvent", t);
      }
    }
    return super.onTouchEvent(event);
  }
  
  @Override
  @RequiresApi(api = Build.VERSION_CODES.LOLLIPOP)
  public void onActivityReenter(int resultCode, Intent data) {
      super.onActivityReenter(resultCode, data);
      if (mOnActivityReenter != null) {
          try {
              mOnActivityReenter.call(resultCode, data);
          } catch (LuaException e) {
              sendError("onActivityReenter", e);
          } catch (Throwable t) {
              sendError("onActivityReenter", t);
          }
      }
  }

  @Override
  public boolean onCreateOptionsMenu(Menu menu) {
    optionsMenu = menu;
    runFunc("onCreateOptionsMenu", menu);
    return super.onCreateOptionsMenu(menu);
  }

  @Override
  public boolean onOptionsItemSelected(MenuItem item) {
    Object ret = null;
    if (!item.hasSubMenu()) ret = runFunc("onOptionsItemSelected", item);
    if (ret != null && ret.getClass() == Boolean.class && (Boolean) ret) return true;
    return super.onOptionsItemSelected(item);
  }

  public Menu getOptionsMenu() {
    return optionsMenu;
  }

  @Override
  public void onCreateContextMenu(ContextMenu menu, View v, ContextMenu.ContextMenuInfo menuInfo) {
    runFunc("onCreateContextMenu", menu, v, menuInfo);
    super.onCreateContextMenu(menu, v, menuInfo);
  }

  @Override
  public boolean onContextItemSelected(MenuItem item) {
    runFunc("onContextItemSelected", item);
    return super.onContextItemSelected(item);
  }

  @Override
  public void onConfigurationChanged(Configuration newConfig) {
    super.onConfigurationChanged(newConfig);
    WindowManager wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
    DisplayMetrics outMetrics = new DisplayMetrics();
    wm.getDefaultDisplay().getMetrics(outMetrics);
    mWidth = outMetrics.widthPixels;
    mHeight = outMetrics.heightPixels;
    runFunc("onConfigurationChanged", newConfig);
  }

  public int getWidth() {
    return mWidth;
  }

  public int getHeight() {
    return mHeight;
  }

  @Override
  public Map getGlobalData() {
    return ((LuaApplication) getApplication()).getGlobalData();
  }

  @Override
  public Object getSharedData() {
    return LuaApplication.getInstance().getSharedData();
  }

  @Override
  public Object getSharedData(String key) {
    return LuaApplication.getInstance().getSharedData(key);
  }

  @Override
  public Object getSharedData(String key, Object def) {
    return LuaApplication.getInstance().getSharedData(key, def);
  }

  @Override
  public boolean setSharedData(String key, Object value) {
    return LuaApplication.getInstance().setSharedData(key, value);
  }

  public boolean bindService(int flag) {
    ServiceConnection conn =
        new ServiceConnection() {
          @Override
          public void onServiceConnected(ComponentName comp, IBinder binder) {
            runFunc("onServiceConnected", comp, ((LuaService.LuaBinder) binder).getService());
          }

          @Override
          public void onServiceDisconnected(ComponentName comp) {
            runFunc("onServiceDisconnected", comp);
          }
        };
    return bindService(conn, flag);
  }

  public boolean bindService(ServiceConnection conn, int flag) {
    Intent service = new Intent(this, LuaService.class);
    service.putExtra("luaDir", luaDir);
    service.putExtra("luaPath", luaPath);
    return super.bindService(service, conn, flag);
  }

  public boolean stopService() {
    return stopService(new Intent(this, LuaService.class));
  }

  public ComponentName startService() {
    return startService(null, null);
  }

  public ComponentName startService(Object[] arg) {
    return startService(null, arg);
  }

  public ComponentName startService(String path) {
    return startService(path, null);
  }

  public ComponentName startService(String path, Object[] arg) {
    Intent intent = new Intent(this, LuaService.class);
    intent.putExtra("luaDir", luaDir);
    intent.putExtra("luaPath", luaPath);
    if (path != null) {
      if (path.charAt(0) != '/')
        intent.setData(Uri.parse("file://" + luaDir + "/" + path + ".lua"));
      else intent.setData(Uri.parse("file://" + path));
    }

    if (arg != null) intent.putExtra(ARG, arg);

    return super.startService(intent);
  }

  public void newActivity(String path, boolean newDocument) throws FileNotFoundException {
    newActivity(1, path, null, newDocument);
  }

  public void newActivity(String path, Object[] arg, boolean newDocument)
      throws FileNotFoundException {
    newActivity(1, path, arg, newDocument);
  }

  public void newActivity(int req, String path, boolean newDocument) throws FileNotFoundException {
    newActivity(req, path, null, newDocument);
  }

  public void newActivity(String path) throws FileNotFoundException {
    newActivity(1, path, new Object[0]);
  }

  public void newActivity(String path, Object[] arg) throws FileNotFoundException {
    newActivity(1, path, arg);
  }

  public void newActivity(int req, String path) throws FileNotFoundException {
    newActivity(req, path, new Object[0]);
  }

  public void newActivity(int req, String path, Object[] arg) throws FileNotFoundException {
    newActivity(req, path, arg, false);
  }

  public void newActivity(int req, String path, Object[] arg, boolean newDocument)
      throws FileNotFoundException {
    Intent intent = new Intent(this, LuaActivity.class);
    if (newDocument) intent = new Intent(this, LuaActivityX.class);

    intent.putExtra(NAME, path);
    if (path.charAt(0) != '/') path = luaDir + "/" + path;
    File f = new File(path);
    if (f.isDirectory() && new File(path + "/main.lua").exists()) path += "/main.lua";
    else if ((f.isDirectory() || !f.exists()) && !path.endsWith(".lua")) path += ".lua";
    if (!new File(path).exists()) throw new FileNotFoundException(path);

    if (newDocument) {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT);
        intent.addFlags(Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
      }
    }

    intent.setData(Uri.parse("file://" + path));

    if (arg != null) intent.putExtra(ARG, arg);
    if (newDocument) startActivity(intent);
    else startActivityForResult(intent, req);
  }

  public void newActivity(String path, int in, int out, boolean newDocument)
      throws FileNotFoundException {
    newActivity(1, path, in, out, null, newDocument);
  }

  public void newActivity(String path, int in, int out, Object[] arg, boolean newDocument)
      throws FileNotFoundException {
    newActivity(1, path, in, out, arg, newDocument);
  }

  public void newActivity(int req, String path, int in, int out, boolean newDocument)
      throws FileNotFoundException {
    newActivity(req, path, in, out, null, newDocument);
  }

  public void newActivity(String path, int in, int out) throws FileNotFoundException {
    newActivity(1, path, in, out, new Object[0]);
  }

  public void newActivity(String path, int in, int out, Object[] arg) throws FileNotFoundException {
    newActivity(1, path, in, out, arg);
  }

  public void newActivity(int req, String path, int in, int out) throws FileNotFoundException {
    newActivity(req, path, in, out, new Object[0]);
  }

  public void newActivity(int req, String path, int in, int out, Object[] arg)
      throws FileNotFoundException {
    newActivity(req, path, in, out, arg, false);
  }

  public void newActivity(int req, String path, int in, int out, Object[] arg, boolean newDocument)
      throws FileNotFoundException {
    Intent intent = new Intent(this, LuaActivity.class);
    if (newDocument) intent = new Intent(this, LuaActivityX.class);
    intent.putExtra(NAME, path);
    if (path.charAt(0) != '/') path = luaDir + "/" + path;
    File f = new File(path);
    if (f.isDirectory() && new File(path + "/main.lua").exists()) path += "/main.lua";
    else if ((f.isDirectory() || !f.exists()) && !path.endsWith(".lua")) path += ".lua";
    if (!new File(path).exists()) throw new FileNotFoundException(path);
    intent.setData(Uri.parse("file://" + path));

    if (newDocument) {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT);
        intent.addFlags(Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
      }
    }

    if (arg != null) intent.putExtra(ARG, arg);
    if (newDocument) startActivity(intent);
    else startActivityForResult(intent, req);
    overridePendingTransition(in, out);
  }

  public void finish(boolean finishTask) {
    if (!finishTask) {
      super.finish();
      return;
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
      Intent intent = getIntent();
      if (intent != null && (intent.getFlags() & Intent.FLAG_ACTIVITY_NEW_DOCUMENT) != 0)
        finishAndRemoveTask();
      else super.finish();
    } else {
      super.finish();
    }
  }

  public LuaAsyncTask newTask(LuaObject func) throws LuaException {
    return newTask(func, null, null);
  }

  public LuaAsyncTask newTask(LuaObject func, LuaObject callback) throws LuaException {
    return newTask(func, null, callback);
  }

  public LuaAsyncTask newTask(LuaObject func, LuaObject update, LuaObject callback)
      throws LuaException {
    return new LuaAsyncTask(this, func, update, callback);
  }

  public LuaThread newThread(LuaObject func) throws LuaException {
    return newThread(func, new Object[0]);
  }

  public LuaThread newThread(LuaObject func, Object[] arg) throws LuaException {
    LuaThread thread = new LuaThread(this, func, true, arg);
    return thread;
  }

  public LuaTimer newTimer(LuaObject func) throws LuaException {
    return newTimer(func, new Object[0]);
  }

  public LuaTimer newTimer(LuaObject func, Object[] arg) throws LuaException {
    return new LuaTimer(this, func, arg);
  }

  public LuaAsyncTask task(long delay, LuaObject func) throws LuaException {
    return task(delay, null, null);
  }

  public LuaAsyncTask task(long delay, Object[] arg, LuaObject func) throws LuaException {
    LuaAsyncTask task = new LuaAsyncTask(this, delay, func);
    task.execute(arg);
    return task;
  }

  public LuaAsyncTask task(LuaObject func) throws LuaException {
    return task(func, null, null, null);
  }

  public LuaAsyncTask task(LuaObject func, Object[] arg) throws LuaException {
    return task(func, arg, null, null);
  }

  public LuaAsyncTask task(LuaObject func, Object[] arg, LuaObject callback) throws LuaException {
    return task(func, null, null, callback);
  }

  public LuaAsyncTask task(LuaObject func, LuaObject update, LuaObject callback)
      throws LuaException {
    return task(func, null, update, callback);
  }

  public LuaAsyncTask task(LuaObject func, Object[] arg, LuaObject update, LuaObject callback)
      throws LuaException {
    LuaAsyncTask task = new LuaAsyncTask(this, func, update, callback);
    task.execute(arg);
    return task;
  }

  public LuaThread thread(LuaObject func) throws LuaException {
    LuaThread thread = newThread(func, new Object[0]);
    thread.start();
    return thread;
  }

  public LuaThread thread(LuaObject func, Object[] arg) throws LuaException {
    LuaThread thread = new LuaThread(this, func, true, arg);
    thread.start();
    return thread;
  }

  public LuaTimer timer(LuaObject func, long period) throws LuaException {
    return timer(func, 0, period, new Object[0]);
  }

  public LuaTimer timer(LuaObject func, long period, Object[] arg) throws LuaException {
    return timer(func, 0, period, arg);
  }

  public LuaTimer timer(LuaObject func, long delay, long period) throws LuaException {
    return timer(func, delay, period, new Object[0]);
  }

  public LuaTimer timer(LuaObject func, long delay, long period, Object[] arg) throws LuaException {
    LuaTimer timer = new LuaTimer(this, func, arg);
    timer.start(delay, period);
    return timer;
  }

  public Ticker ticker(final LuaObject func, long period) throws LuaException {
    Ticker timer = new Ticker();
    timer.setOnTickListener(
        new Ticker.OnTickListener() {
          @Override
          public void onTick() {
            try {
              func.call();
            } catch (LuaException e) {
              sendError("onTick", e);
            } catch (Throwable t) {
              // 定时回调在 CPU/主线程执行,state 关闭后不能再向外抛
              sendError("onTick", t);
            }
          }
        });
    timer.start();
    timer.setPeriod(period);
    return timer;
  }

  public void setContentView(String layout) throws LuaException {
    setContentView(layout, null);
  }

  public void setContentView(String layout, LuaObject env) throws LuaException {
    LuaObject loadlayout = L.getLuaObject("loadlayout");
    View view = (View) loadlayout.call(layout, env);
    super.setContentView(view);
  }

  public void setContentView(LuaObject layout) throws LuaException {
    setContentView(layout, null);
  }

  public void setContentView(LuaObject layout, LuaObject env) throws LuaException {
    LuaObject loadlayout = L.getLuaObject("loadlayout");
    View view = null;
    if (layout.isString()) view = (View) loadlayout.call(layout.getString(), env);
    else if (layout.isTable()) view = (View) loadlayout.call(layout, env);
    else throw new LuaException("layout may be table or string.");
    super.setContentView(view);
  }

  public void result(Object[] data) {
    Intent res = new Intent();
    res.putExtra(NAME, getIntent().getStringExtra(NAME));
    res.putExtra(DATA, data);
    setResult(0, res);
    finish();
  }

  private void initLua() throws Exception {
    L = LuaStateFactory.newLuaState();
    L.openLibs();
    L.pushJavaObject(this);
    L.setGlobal("activity");
    L.getGlobal("activity");
    L.setGlobal("this");

    L.pushJavaObject(com.luaforge.studio.core.R.class);
    L.setGlobal("R");

    L.newTable();
    L.pushJavaObject(com.google.android.material.R.class);
    L.setField(-2, "R");
    L.setGlobal("material");

    L.newTable();
    L.pushJavaObject(androidx.appcompat.R.class);
    L.setField(-2, "R");
    L.setGlobal("androidx");

    L.newTable();
    L.pushJavaObject(android.R.class);
    L.setField(-2, "R");
    L.setGlobal("android");

    L.pushContext(this);
    L.getGlobal("luajava");
    L.pushString(luaExtDir);
    L.setField(-2, "luaextdir");
    L.pushString(luaDir);
    L.setField(-2, "luadir");
    L.pushString(luaPath);
    L.setField(-2, "luapath");
    L.pop(1);
    initENV();

    JavaFunction print = new LuaPrint(this, L);
    print.register("print");

    L.getGlobal("package");
    L.pushString(luaLpath);
    L.setField(-2, "path");
    L.pushString(luaCpath);
    L.setField(-2, "cpath");
    L.pop(1);

    JavaFunction set =
        new JavaFunction(L) {
          @Override
          public int execute() throws LuaException {
            LuaThread thread = (LuaThread) L.toJavaObject(2);
            thread.set(L.toString(3), L.toJavaObject(4));
            return 0;
          }
        };
    set.register("set");

    JavaFunction call =
        new JavaFunction(L) {
          @Override
          public int execute() throws LuaException {
            LuaThread thread = (LuaThread) L.toJavaObject(2);
            int top = L.getTop();
            if (top > 3) {
              Object[] args = new Object[top - 3];
              for (int i = 4; i <= top; i++) {
                args[i - 4] = L.toJavaObject(i);
              }
              thread.call(L.toString(3), args);
            } else if (top == 3) {
              thread.call(L.toString(3));
            }
            return 0;
          }
        };
    call.register("call");
  }

  /**
   * 注册 Lua 侧 Compose 全局函数(compose / composeContent / state / Column / Text ...)。
   *
   * <p>桥随 core 一起编译(内置桥),不存在其他分发方式。注册失败只记一条日志,
   * 不抛异常、不提示 —— 没用 Compose 的项目不应该看到任何噪音,用了的项目
   * 也只是拿不到 {@code compose} 函数,页面本身照常启动。
   *
   * <p>入口走 {@code LuaComposeLoader.register} 而非直接调 {@code LuaCompose.register},
   * 目的是失败隔离:注册过程要建 60 多个 {@code JavaFunction} 并逐个注册全局名,
   * 任何一处抛错都被收敛成日志,而不是让 {@code doFile} 整体失败。
   */
  private void registerComposeBridge() {
    try {
      com.luaforge.studio.compose.LuaComposeLoader.Result r =
          com.luaforge.studio.compose.LuaComposeLoader.INSTANCE.register(L, this);
      if (r.getSource() == com.luaforge.studio.compose.LuaComposeLoader.Source.NONE) {
        Log.i("LuaActivity", "Compose 桥未启用: " + r.getDetail());
      }
    } catch (Throwable t) {
      // 桥不可用绝不能影响页面启动
      Log.w("LuaActivity", "注册 Compose 桥失败: " + t.getMessage());
    }
  }

  /**
   * 应用产物声明的字节码签名标识。
   *
   * <p>构建期若开启了「使用项目加密标识」,会把签名写进 settings.json 的
   * {@code bytecode_signature}。运行期必须用同一个值去 undump,否则自己
   * 写出的字节码自己读不回来(报 "not a binary chunk")。
   *
   * <p>字段缺失表示"用默认标识",这是最常见的情况,此时不调用 native 设置,
   * 行为与旧版本完全一致。
   */
  private void applyBytecodeSignature(Map<String, Object> settings) {
    Object raw = settings.get("bytecode_signature");
    if (!(raw instanceof String)) return;

    // **不要 trim**:构建期写入的签名体末尾带一个换行(与默认标识
    // "LuaForge-Studio\n" 保持同一形态),它是签名体的一部分。
    // 这里若去掉,运行期算出的体就比构建期短一个字节,校验必然失败,
    // 表现为启动即 "not a binary chunk"。
    String body = (String) raw;
    if (body.isEmpty()) return;

    try {
      com.luajava.LuaState.setBytecodeSignature(body);
    } catch (Throwable t) {
      // 设不上就等于签名不匹配,后续加载必然失败。抛出可读错误,
      // 而不是让用户看到 "not a binary chunk" 这种无从下手的提示。
      throw new IllegalStateException(
          "无法应用字节码签名标识(settings.json 的 bytecode_signature=" + body + "): "
              + t.getMessage(), t);
    }
  }

  /**
   * 校验 {@code settings.json} 里的 {@code encryptor} 声明。
   *
   * <p>没声明 = 无自定义加密,合法(1.7.1 及更早的产物都是这种)。
   * 声明了但 {@link com.luaforge.studio.crypto.EncryptorRegistry} 里没有对应
   * 实现时抛错 —— 继续跑下去只会得到"脚本加载失败"这种无从下手的报错。
   */
  private void verifyEncryptorDeclaration(Map<String, Object> settings) {
    com.luaforge.studio.crypto.EncryptorSpec spec;
    try {
      spec = com.luaforge.studio.crypto.EncryptorSpec.fromSettings(settings);
    } catch (IllegalStateException e) {
      throw new IllegalStateException("settings.json 的 encryptor 声明非法: " + e.getMessage(), e);
    }
    if (spec == null) return;

    // Kotlin 的 val 属性在 Java 侧只能通过 getter 访问(spec.id 会被解析成
    // 访问私有字段,编译报 "has private access")。
    if (com.luaforge.studio.crypto.EncryptorRegistry.findLoader(spec.getId()) == null) {
      throw new IllegalStateException(
          "本项目使用自定义加密方案 \"" + spec.getId() + "\"(v" + spec.getVersion()
              + "),但当前运行时未注册对应的解密实现,无法加载脚本。"
              + "请安装该方案对应的插件,或改用未加密构建。");
    }
  }

  public void setDebug(boolean isDebug) {
    mDebug = isDebug;
  }

  private void initENV() throws LuaException {
    if (!new File(luaDir + "/settings.json").exists()) return;

    try {
      L.newTable();
      LuaObject env = L.getLuaObject(-1);
      L.setUpValue(-2, 1);

      // settings.json 落盘时是加密的(见 SettingsCipher),必须先解密再解析。
      // 直接 read 出来会是 "LFSET1:..." 这样的密文,parseObject 立刻失败,
      // 表现为"应用标题变成 null、debugmode 失效、global_utils 不注册"。
      Map<String, Object> jsonMap =
          com.luaforge.studio.utils.JsonUtil.parseObject(
              com.luaforge.studio.utils.SettingsCipher.decrypt(
                  com.androlua.util.FileUtil.read(luaDir + "/settings.json")));

      // 字节码签名标识:必须**在任何脚本被加载之前**设置。
      // initENV 由 initLua 调用,早于 doFile/require,所以这个位置是安全的。
      applyBytecodeSignature(jsonMap);

      // 校验加密方案声明:声明了自定义方案但本机没有对应实现时,
      // 后续所有 require 都读不出脚本。这里提前失败并给出可读原因,
      // 而不是让用户面对"加载脚本失败: 二进制 chunk 损坏"这种提示。
      verifyEncryptorDeclaration(jsonMap);

      Map<String, Object> application = (Map<String, Object>) jsonMap.get("application");
      // application 整段缺失时下面会 NPE;给个空表,让其余默认行为生效
      if (application == null) application = new java.util.HashMap<>();

      String label = (String) application.get("label");
      Object debugValue = application.get("debugmode");

      setTitle(label);
      // 显式判空:debugmode 缺失时 get 返回 null,直接拆箱成 boolean 会 NPE
      // (崩溃点在 initENV,栈里只看到 "NullPointerException",很难联想到是
      //  settings.json 少写了一个字段)。缺失时按 true 处理,与字段默认值一致。
      mDebug = debugValue instanceof Boolean ? (Boolean) debugValue : true;

      @SuppressWarnings("unchecked")
      List<String> globalUtils = (List<String>) jsonMap.get("global_utils");

      if (globalUtils != null && !globalUtils.isEmpty()) {
        LuaFunctionRegistrar registrar = new LuaFunctionRegistrar(L, this, luaDir);
        registrar.registerSelectedFunctions(globalUtils);
      }

      // 自动申请权限(项目属性里的开关,默认关闭)。
      // 只有显式写 true 才动作 —— settings.json 里没有这个键的老项目行为完全不变。
      //
      // 延后到消息队列:initENV 在 onCreate 中途执行,此刻 content view 还没设好。
      // 直接 requestPermissions 会让系统对话框压在尚未建完的界面上,随后的
      // setContentView 又把背景换掉,观感上像"弹窗闪了一下就没了"。
      Object autoRequest = jsonMap.get("auto_request_permissions");
      if (Boolean.TRUE.equals(autoRequest)) {
        Object rawPermissions = jsonMap.get("user_permission");
        if (rawPermissions instanceof List) {
          final List<?> declared = (List<?>) rawPermissions;
          getWindow().getDecorView().post(() -> requestDeclaredPermissions(declared));
        }
      }

    } catch (Exception e) {
      sendMsg(e.getMessage());
    }
  }

  @Override
  public void setTitle(CharSequence title) {
    super.setTitle(title);
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
      ActivityManager.TaskDescription tDesc = new ActivityManager.TaskDescription(title.toString());
      setTaskDescription(tDesc);
    }
  }

  /**
   * Lua 虚拟机是否仍可用。
   *
   * <p>onDestroy 会关闭 {@link LuaState}(否则每个页面泄漏一整个 Lua VM,
   * 见 onDestroy 里 close 那段注释)。而页面销毁后仍可能有迟到回调触碰 L:
   * 后台线程回的 {@code push()}/{@code set()}(经 MainHandler 投递)、
   * 定时器、以及 MCP 侧按 luaDir 找到句柄后的调用。
   *
   * <p>{@link LuaState#close()} 会把 native 指针置 0,之后再调任何
   * {@code _xxx(0, ...)} 都是空指针 —— 直接崩,而不是抛 LuaException。
   * 所以每个对外入口先过这一关,把"已关闭"降级成"静默返回"。
   */
  private boolean luaAlive() {
    return L != null && !L.isClosed();
  }

  public Object doFile(String filePath) {
    return doFile(filePath, new Object[0]);
  }

  public Object doFile(String filePath, Object[] args) {
    if (!luaAlive()) return null;
    int ok = 0;
    try {
      if (filePath.charAt(0) != '/') filePath = luaDir + "/" + filePath;

      L.setTop(0);
      ok = L.LloadFile(filePath);

      if (ok == 0) {
        L.getGlobal("debug");
        L.getField(-1, "traceback");
        L.remove(-2);
        L.insert(-2);
        int l = args.length;
        for (int i = 0; i < l; i++) {
          L.pushObjectValue(args[i]);
        }
        ok = L.pcall(l, 1, -2 - l);
        if (ok == 0) {
          return L.toJavaObject(-1);
        }
      }
      Intent res = new Intent();
      res.putExtra(DATA, L.toString(-1));
      setResult(ok, res);
      throw new LuaException(errorReason(ok) + ": " + L.toString(-1));
    } catch (LuaException e) {
      setTitle(errorReason(ok));
      setContentView(layout);
      sendMsg(e.getMessage());
      String s = e.getMessage();
      String p = "android.permission.";
      int i = s.indexOf(p);
      if (i > 0) {
        i = i + p.length();
        int n = s.indexOf(".", i);
        if (n > i) {
          String m = s.substring(i, n);
          L.getGlobal("require");
          L.pushString("permission");
          L.pcall(1, 0, 0);
          L.getGlobal("permission_info");
          L.getField(-1, m);
          if (L.isString(-1)) m = m + " (" + L.toString(-1) + ")";
          sendMsg("权限错误: " + m);
          return null;
        }
      }
      if (isUpdata) {}
    } catch (Throwable t) {
      // 上面 catch(LuaException) 的分支里仍会继续调 L.*(取权限提示),
      // state 已关闭时这些调用抛 IllegalStateException。本方法由脚本/主线程调用,
      // 不能让异常逃出去。
      sendMsg(String.valueOf(t.getMessage()));
    }

    return null;
  }

  public Object doAsset(String name, Object[] args) {
    if (!luaAlive()) return null;
    int ok = 0;
    try {
      byte[] bytes = readAsset(name);
      L.setTop(0);
      ok = L.LloadBuffer(bytes, name);

      if (ok == 0) {
        L.getGlobal("debug");
        L.getField(-1, "traceback");
        L.remove(-2);
        L.insert(-2);
        int l = args.length;
        for (int i = 0; i < l; i++) {
          L.pushObjectValue(args[i]);
        }
        ok = L.pcall(l, 0, -2 - l);
        if (ok == 0) {
          return L.toJavaObject(-1);
        }
      }
      throw new LuaException(errorReason(ok) + ": " + L.toString(-1));
    } catch (Exception e) {
      setTitle(errorReason(ok));
      setContentView(layout);
      sendMsg(e.getMessage());
    }

    return null;
  }

  public Object runFunc(String funcName, Object... args) {
    if (luaAlive()) {
      synchronized (L) {
        try {
          L.setTop(0);
          L.pushGlobalTable();
          L.pushString(funcName);
          L.rawGet(-2);
          if (L.isFunction(-1)) {
            L.getGlobal("debug");
            L.getField(-1, "traceback");
            L.remove(-2);
            L.insert(-2);

            int l = args.length;
            for (int i = 0; i < l; i++) {
              L.pushObjectValue(args[i]);
            }

            int ok = L.pcall(l, 1, -2 - l);
            if (ok == 0) {
              return L.toJavaObject(-1);
            }
            throw new LuaException(errorReason(ok) + ": " + L.toString(-1));
          }
        } catch (LuaException e) {
          sendError(funcName, e);
        } catch (Throwable t) {
          // Java 侧桥接异常(如 LuaJava 反射失败)同样不能逃逸
          sendError(funcName, t);
        }
      }
    }
    return null;
  }

  public Object doString(String funcSrc, Object... args) {
    if (!luaAlive()) return null;
    try {
      L.setTop(0);
      int ok = L.LloadString(funcSrc);

      if (ok == 0) {
        L.getGlobal("debug");
        L.getField(-1, "traceback");
        L.remove(-2);
        L.insert(-2);

        int l = args.length;
        for (int i = 0; i < l; i++) {
          L.pushObjectValue(args[i]);
        }

        ok = L.pcall(l, 1, -2 - l);
        if (ok == 0) {
          return L.toJavaObject(-1);
        }
      }
      throw new LuaException(errorReason(ok) + ": " + L.toString(-1));
    } catch (LuaException e) {
      sendMsg(e.getMessage());
    } catch (Throwable t) {
      sendError("doString", t);
    }
    return null;
  }

  private String errorReason(int error) {
    switch (error) {
      case 6:
        return "error error";
      case 5:
        return "GC error";
      case 4:
        return "Out of memory";
      case 3:
        return "Syntax error";
      case 2:
        return "Runtime error";
      case 1:
        return "Yield error";
    }
    return "Unknown error " + error;
  }

  public byte[] readAsset(String name) throws IOException {
    AssetManager am = getAssets();
    InputStream is = am.open(name);
    byte[] ret = readAll(is);
    is.close();
    return ret;
  }

  public void showLogs() {
    new AlertDialog.Builder(this)
        .setTitle("Logs")
        .setAdapter(adapter, null)
        .setPositiveButton(android.R.string.ok, null)
        .create()
        .show();
  }

  public void sendMsg(String msg) {
    Message message = new Message();
    Bundle bundle = new Bundle();
    bundle.putString(DATA, msg);
    message.setData(bundle);
    message.what = 0;
    handler.sendMessage(message);
    Log.i("lua", msg);
    // 同步落盘到 luaforge.log:此前仅写 logcat,导致 Lua 运行时错误无从排查
    RuntimeLog.logLua(msg);
  }

  @Override
  public void sendError(String title, Exception msg) {
    sendError(title, (Throwable) msg);
  }

  /**
   * 统一错误出口(接收 Throwable)。
   *
   * 相比只接收 Exception,这里还能拦下 Error(如 StackOverflowError / OutOfMemoryError
   * 在 Lua 回调里抛出),避免其逃逸成未捕获异常触发全局 CrashManager 结束进程,
   * 从而连带正在编辑的项目一起被关掉。
   *
   * 带重入守卫:onError 回调又报错时会再次进入本方法,此时只落盘、不再回调,防止递归。
   */
  public void sendError(String title, Throwable msg) {
    String detail = errorDetail(msg);
    RuntimeLog.error(pageName + "." + title, title + ": " + detail, msg);
    if (inSendError) {
      return;
    }
    inSendError = true;
    try {
      Object ret = runFunc("onError", title, msg);
      if (ret != null && ret.getClass() == Boolean.class && (Boolean) ret) {
      } else {
        sendMsg(title + ": " + detail);
      }
    } catch (Throwable t) {
      // 回退路径本身出错也不能再抛,否则等于没兜住
      RuntimeLog.error(pageName + ".sendError", "下发错误失败: " + errorDetail(t), t);
    } finally {
      inSendError = false;
    }
  }

  private static String errorDetail(Throwable t) {
    if (t == null) return "unknown error";
    String m = t.getMessage();
    return m != null ? m : t.getClass().getSimpleName();
  }

  /*
  @SuppressLint("ShowToast")
  public void showToast(String text) {
      long now = System.currentTimeMillis();
      status.append(text + "\n");
      adapter.add(text);
      if (toast == null || now - lastShow > 1000) {
          toastbuilder.setLength(0);
          toast = Toast.makeText(this, text, Toast.LENGTH_LONG);
          toastbuilder.append(text);
          toast.show();
      } else {
          toastbuilder.append("\n");
          toastbuilder.append(text);
          toast.setText(toastbuilder.toString());
          toast.setDuration(Toast.LENGTH_LONG);
      }
      lastShow = now;
  }
  */

  @SuppressLint("ShowToast")
  public void showToast(String text) {
    long now = System.currentTimeMillis();
    if (toast == null || now - lastShow > 1000) {
      toastbuilder.setLength(0);
      toastbuilder.append(text);

      LayoutInflater inflater = LayoutInflater.from(this);
      View layout = inflater.inflate(R.layout.toast, null);
      TextView tv = layout.findViewById(R.id.toast_text);
      tv.setText(toastbuilder.toString());

      toast = new Toast(getApplicationContext());
      toast.setView(layout);
      toast.setDuration(Toast.LENGTH_LONG);
      toast.show();
    } else {
      toastbuilder.append("\n").append(text);
      // 防无限增长:超限时丢弃前半,保留尾部长文本
      if (toastbuilder.length() > MAX_TOAST_CHARS) {
        toastbuilder.delete(0, toastbuilder.length() - MAX_TOAST_CHARS / 2);
      }
      // 合并刷新:同一帧内到达的多条日志只更新一次 UI。
      // 不这样做的话,循环里连续 print 100 行会触发 100 次 setText + show,
      // 每次都触发 Toast 窗口的重新测量与绘制。
      if (!toastRefreshPending) {
        toastRefreshPending = true;
        handler.post(
            new Runnable() {
              @Override
              public void run() {
                toastRefreshPending = false;
                if (toast == null) return;
                View view = toast.getView();
                if (view == null) return;
                TextView tv = view.findViewById(R.id.toast_text);
                if (tv != null) {
                  tv.setText(toastbuilder.toString());
                  tv.scrollTo(0, tv.getLineHeight() * tv.getLineCount());
                }
              }
            });
      }
    }
    lastShow = now;
  }

  /**
   * 有界追加一条日志到面板(TextView + ListView)。
   *
   * 超出 {@link #MAX_LOG_LINES} 时按 1/4 批量丢弃最旧部分:
   * 逐条 remove 会在高频输出下产生 O(n) 抖动,批量裁剪把均摊成本降到 O(1)。
   */
  private void recordLogLine(String data) {
    // status/list 只在 onError 时才被 setContentView 显示出来。正常运行
    // (项目自己的布局)时它们是**不可见**的,但 TextView.append 每次都触发
    // 完整文本重排 + measure,高频 print 下这就是编辑器内运行明显卡顿的主因之一
    // (构建包通常 debugmode=false,print 不进来,所以显得更流畅)。
    //
    // 只在面板确实挂在窗口上时才更新视图,否则仅维护数据模型。
    boolean visible = status.isAttachedToWindow();
    if (visible) {
      // 注意:TextView.append(...) 返回 void,不能链式调用;须分两句。
      status.append(data);
      status.append("\n");
    }
    adapter.add(data);
    int over = adapter.getCount() - MAX_LOG_LINES;
    if (over > 0) {
      int drop = Math.max(over, MAX_LOG_LINES / 4);
      adapter.setNotifyOnChange(false);
      for (int i = 0; i < drop && adapter.getCount() > 1; i++) {
        adapter.remove(0);
      }
      adapter.notifyDataSetChanged();
      if (!visible) return;
      // status 同步裁剪:保留尾部对应的若干行,避免 TextView 文本无限增长
      CharSequence cs = status.getText();
      int keep = MAX_LOG_LINES;
      int idx = cs.length();
      for (int nl = 0; nl < keep && idx > 0; nl++) {
        int p = lastIndexOf(cs, '\n', idx - 1);
        if (p < 0) {
          idx = 0;
          break;
        }
        idx = p;
      }
      if (idx > 0) {
        status.setText(cs.subSequence(idx + 1, cs.length()));
      }
    }
  }

  private static int lastIndexOf(CharSequence cs, char c, int from) {
    for (int i = from; i >= 0; i--) {
      if (cs.charAt(i) == c) return i;
    }
    return -1;
  }

  /**
   * 由调试浮窗脚本调用:标记本页是否已接管 print/onError。
   * 接管期间 sendMsg 只落盘、不再屏幕回显;浮窗销毁时复位。
   */
  public void setDebuggerActive(boolean active) {
    this.debuggerActive = active;
  }

  private void setField(String key, Object value) {
    if (!luaAlive()) return;
    synchronized (L) {
      try {
        L.pushObjectValue(value);
        L.setGlobal(key);
      } catch (LuaException e) {
        sendError("setField", e);
      } catch (Throwable t) {
        // 取锁期间 state 可能被关闭(L.pushObjectValue 会抛 IllegalStateException)
        sendError("setField", t);
      }
    }
  }

  public void call(String func) {
    push(2, func);
  }

  public void call(String func, Object[] args) {
    if (args.length == 0) push(2, func);
    else push(3, func, args);
  }

  public void set(String key, Object value) {
    push(1, key, new Object[] {value});
  }

  public Object get(String key) throws LuaException {
    if (!luaAlive()) return null;
    synchronized (L) {
      L.getGlobal(key);
      return L.toJavaObject(-1);
    }
  }

  public void push(int what, String s) {
    Message message = new Message();
    Bundle bundle = new Bundle();
    bundle.putString(DATA, s);
    message.setData(bundle);
    message.what = what;

    handler.sendMessage(message);
  }

  public void push(int what, String s, Object[] args) {
    Message message = new Message();
    Bundle bundle = new Bundle();
    bundle.putString(DATA, s);
    bundle.putSerializable("args", args);
    message.setData(bundle);
    message.what = what;

    handler.sendMessage(message);
  }

  public class MainHandler extends Handler {
    @Override
    public void handleMessage(Message msg) {
      super.handleMessage(msg);
      switch (msg.what) {
        case 0:
          {
            String data = msg.getData().getString(DATA);
            // 调试浮窗已接管时不再弹屏幕 Toast:print 只在浮窗内展示
            if (mDebug && !debuggerActive) showToast(data);
            recordLogLine(data);
          }
          break;
        case 1:
          {
            try {
              Bundle data = msg.getData();
              setField(data.getString(DATA), ((Object[]) data.getSerializable("args"))[0]);
            } catch (Throwable t) {
              // 主线程 Handler 里抛出的异常会直接终止进程,这里必须兜住
              sendError("setField", t);
            }
          }
          break;
        case 2:
          {
            try {
              String src = msg.getData().getString(DATA);
              runFunc(src);
            } catch (Throwable t) {
              sendError("MainHandler", t);
            }
          }
          break;
        case 3:
          {
            try {
              String src = msg.getData().getString(DATA);
              Serializable args = msg.getData().getSerializable("args");
              runFunc(src, (Object[]) args);
            } catch (Throwable t) {
              sendError("MainHandler", t);
            }
          }
      }
    }
  }
}

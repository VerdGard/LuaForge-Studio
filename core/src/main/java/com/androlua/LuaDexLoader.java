package com.androlua;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.AssetManager;
import android.content.res.Resources;
import android.os.Build;
import android.os.Environment;

import com.luajava.LuaException;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;

import dalvik.system.DexClassLoader;

public class LuaDexLoader {
    private static final HashMap<String, LuaDexClassLoader> dexCache = new HashMap<String, LuaDexClassLoader>();
    private final ArrayList<ClassLoader> dexList = new ArrayList<ClassLoader>();
    private final HashMap<String, String> libCache = new HashMap<String, String>();

    private final LuaContext mContext;

    private final String luaDir;

    private AssetManager mAssetManager;

    private LuaResources mResources;
    private Resources.Theme mTheme;
    private final String odexDir;
    private final String privateLibsDir;

    /** 设备首选 ABI(如 arm64-v8a / armeabi-v7a),用于 lib/<abi>/ 选择。 */
    private final String primaryAbi;

    /**
     * 构建期"已合并 dex 清单"的文件名(位于项目 `libs/` 下)。
     *
     * 与 app 侧 `ApkBuilder.MERGED_DEX_MARKER` 必须一致。
     *
     * <p>开启「合并 libs dex」后,构建会把 `assets/libs/*.dex` 移进 APK 的
     * `classes*.dex` 并**删除原文件**;而脚本里仍写 `loadDex("libs/X.dex")`。
     * 没有这份清单,加载器只能按原路径找文件,直接报
     * `X.dex not found` —— 这正是"开了合并就崩"的成因。
     */
    private static final String MERGED_DEX_MARKER = ".merged_dex";

    /**
     * 与 app 侧 `ApkBuilder.MERGED_SO_MARKER` 必须一致。
     *
     * <p>构建期写入"哪些项目原生库被提升到了 APK 根级 lib/"。运行时只登记
     * 清单里的这些模块,而**不是**把 {@code nativeLibraryDir} 里所有 .so 都
     * 当成 Lua 模块 —— 那里还有模板支撑库与第三方库,按文件名猜模块名会把
     * {@code require "androidx.appcompat..."} 误配到 {@code libandroidx_*.so},
     * 报 "undefined symbol: luaopen_androidx_..."。
     */
    private static final String MERGED_SO_MARKER = ".merged_so";

    /** 已提升到 APK 根级的原生库名单(懒解析,只读一次)。 */
    private java.util.Set<String> mergedSoCache;

    /** 已合并到宿主 APK 的 dex 名单(懒解析,只读一次)。 */
    private java.util.Set<String> mergedDexNames;

    public LuaDexLoader(LuaContext context) {
        mContext = context;
        luaDir = context.getLuaDir();
        LuaApplication app = LuaApplication.getInstance();
        odexDir = app.getOdexDir();
        primaryAbi = Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "";

        // 初始化私有libs目录
        Context ctx = mContext.getContext();
        privateLibsDir = new File(ctx.getFilesDir(), "private_libs").getAbsolutePath();
        File dir = new File(privateLibsDir);
        if (!dir.exists()) {
            dir.mkdirs();
        }
    }

    public Resources.Theme getTheme() {
        return mTheme;
    }

    public ArrayList<ClassLoader> getClassLoaders() {
        return dexList;
    }

    public LuaDexClassLoader loadApp(String pkg) {
        try {
            LuaDexClassLoader dex = dexCache.get(pkg);
            if (dex == null) {
                PackageManager manager = mContext.getContext().getPackageManager();
                ApplicationInfo info = manager.getPackageInfo(pkg, 0).applicationInfo;
                dex = new LuaDexClassLoader(info.publicSourceDir,
                        LuaApplication.getInstance().getOdexDir(),
                        info.nativeLibraryDir,
                        mContext.getContext().getClassLoader());
                dexCache.put(pkg, dex);
            }
            if (!dexList.contains(dex)) {
                dexList.add(dex);
            }
            return dex;
        } catch (PackageManager.NameNotFoundException e) {
            e.printStackTrace();
        }
        return null;
    }

    public void loadLibs() throws LuaException {
        // 1. libs/:只放 class 类库(.dex/.jar),走动态类加载。
        //
        //    **不再支持 .so**:原生库一律放在 lib/<abi>/ 下(见 loadArchLibs)。
        //    原因:libs/ 是平铺目录,同一份 .so 没法同时容纳多个 ABI;而 Android
        //    打包时只会把根级 lib/<abi>/ 当原生库目录,assets 里的 .so 必须手动
        //    复制到私有目录才能 dlopen —— 两套机制并存只会让人不知道把文件放哪。
        File[] libs = new File(mContext.getLuaDir() + "/libs").listFiles();
        if (libs != null) {
            for (File f : libs) {
                if (f.isDirectory())
                    continue;
                // 合并清单不是可加载的库,跳过(否则会拿它当 dex 去开)
                if (MERGED_DEX_MARKER.equals(f.getName())
                        || MERGED_SO_MARKER.equals(f.getName()))
                    continue;
                String name = f.getName();
                if (name.endsWith(".so")) {
                    // 老项目可能还留着 libs/*.so。不静默忽略,也不假装能用:
                    // 明确告知"已不支持,请移到 lib/<abi>/"。
                    android.util.Log.w("LuaDexLoader",
                            "libs/" + name + " 已不再支持,请移到 lib/<abi>/ 目录");
                    continue;
                }
                loadDex(f.getAbsolutePath());
            }
        }
        // 2. lib/:分架构原生库(优先 lib/<abi>/,其次 lib/ 下的扁平 .so)。
        loadArchLibs();
    }

    /**
     * 加载项目 `lib/` 目录下与设备架构匹配的原生库。
     *
     * <p>目录约定(区分架构):
     * <pre>
     *   lib/arm64-v8a/libxxx.so
     *   lib/armeabi-v7a/libxxx.so
     *   lib/libxxx.so            // 扁平兜底(不分架构)
     * </pre>
     *
     * <p>只加载与设备首选 ABI({@link android.os.Build#SUPPORTED_ABIS}[0]) 匹配的子目录;
     * 若不存在该 ABI 子目录,再退回 `lib/` 下的扁平 .so。加载后经
     * {@link #getLibrarys()} 暴露给 Lua 的 `require`。
     *
     * <p><b>与打包的关系</b>:构建时开启「资源合并」会把项目的
     * `lib/&lt;abi&gt;/*.so` 提升到 APK 根级 `lib/&lt;abi&gt;/`,由系统 linker 直接加载;
     * 此时项目目录下的 `lib/` 已被搬空,本方法遍历不到文件是**正常**的。
     * 未开启合并(或本地直跑未打包)时仍走这里的"复制到私有目录再 dlopen"路径,
     * 两条路都保留,互不冲突。
     */
    public void loadArchLibs() throws LuaException {
        File libRoot = new File(mContext.getLuaDir() + "/lib");
        if (libRoot.isDirectory()) {
            File abiDir = new File(libRoot, primaryAbi);
            File[] files = abiDir.isDirectory() ? abiDir.listFiles() : libRoot.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (f.isDirectory())
                        continue;
                    String name = f.getName();
                    if (!name.endsWith(".so"))
                        continue;
                    loadLibFrom(f, name);
                }
            }
        }

        // 合并模式下项目 lib/ 已被搬空,上面的遍历什么也拿不到。
        // 但 Lua 侧的 require 依赖 libCache 才能找到模块(见 import.lua 的 libsloader),
        // 所以必须把"已随 APK 一起安装的原生库"也登记进去 —— 否则合并一开,
        // require "cjson" 之类就全废了。
        registerInstalledNativeLibs();
    }

    /**
     * 把 APK 自带的原生库登记进 libCache。
     *
     * <p>这些 .so 由系统从 APK 的 {@code lib/<abi>/} 解出到
     * {@code ApplicationInfo.nativeLibraryDir},可以直接按文件名 require,
     * 不需要再复制到私有目录。
     *
     * <p>只登记**当前构建确实带上的**那些:合并模式下项目 lib/ 已空,
     * 这里就是唯一的来源;未合并时上面的 loadLibFrom 已经登记过,
     * 重复写入同一模块名无害(后写覆盖前写,路径都指向可加载位置)。
     */
    private void registerInstalledNativeLibs() {
        java.util.Set<String> declared = mergedSoNames();
        if (declared.isEmpty())
            return;

        try {
            // 系统把 APK 根级 lib/<abi>/ 解出到这里
            File dir = new File(mContext.getContext().getApplicationInfo().nativeLibraryDir);
            for (String name : declared) {
                File so = new File(dir, name);
                if (!so.isFile())
                    continue;
                String fn = moduleName(name);
                // 已在别处登记过的保留原路径
                if (!libCache.containsKey(fn)) {
                    libCache.put(fn, so.getAbsolutePath());
                }
            }
        } catch (Throwable t) {
            // 登记失败不该阻断启动:未合并的项目走 loadLibFrom 仍然可用
            android.util.Log.w("LuaDexLoader", "登记 APK 原生库失败: " + t.getMessage());
        }
    }

    /** 读取构建期写下的"已提升到 APK 根级的原生库"清单;没有则返回空集。 */
    private java.util.Set<String> mergedSoNames() {
        if (mergedSoCache != null)
            return mergedSoCache;

        java.util.Set<String> names = new java.util.LinkedHashSet<>();
        try {
            File marker = new File(mContext.getLuaDir() + "/libs/" + MERGED_SO_MARKER);
            if (marker.isFile()) {
                try (java.io.BufferedReader br = new java.io.BufferedReader(
                        new java.io.InputStreamReader(
                                new java.io.FileInputStream(marker), java.nio.charset.StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        String trimmed = line.trim();
                        if (!trimmed.isEmpty()) {
                            names.add(trimmed);
                        }
                    }
                }
            }
        } catch (Throwable t) {
            android.util.Log.w("LuaDexLoader", "读取原生库清单失败: " + t.getMessage());
        }
        mergedSoCache = names;
        return names;
    }

    /** 从指定 .so 文件加载并按模块名缓存(供 `require` 使用)。 */
    private void loadLibFrom(File src, String name) throws LuaException {
        String fn = moduleName(name);
        String dir = mContext.getContext().getDir(fn, Context.MODE_PRIVATE).getAbsolutePath();
        String libPath = dir + "/lib" + fn + ".so";
        File dst = new File(libPath);
        if (!dst.exists()) {
            if (!src.exists())
                throw new LuaException("can not find lib " + name);
            LuaUtil.copyFile(src.getAbsolutePath(), libPath);
        }
        libCache.put(fn, libPath);
    }

    /** 从 .so 文件名解析模块名:`libfoo.so` / `foo.so` -> `foo`。 */
    private static String moduleName(String name) {
        String fn = name;
        int i = name.indexOf(".");
        if (i > 0)
            fn = name.substring(0, i);
        if (fn.startsWith("lib"))
            fn = fn.substring(3);
        return fn;
    }

    public void loadLib(String name) throws LuaException {
        String fn = moduleName(name);
        String libDir = mContext.getContext().getDir(fn, Context.MODE_PRIVATE).getAbsolutePath();
        String libPath = libDir + "/lib" + fn + ".so";
        File f = new File(libPath);
        if (!f.exists()) {
            f = new File(luaDir + "/libs/lib" + fn + ".so");
            if (!f.exists())
                throw new LuaException("can not find lib " + name);
            LuaUtil.copyFile(luaDir + "/libs/lib" + fn + ".so", libPath);
        }
        libCache.put(fn, libPath);
    }

    public HashMap<String, String> getLibrarys() {
        return libCache;
    }

    public DexClassLoader loadDex(String path) throws LuaException {
        LuaDexClassLoader dex = dexCache.get(path);
        if (dex == null)
            dex = loadApp(path);
        if (dex == null) {
            String name = path;
            if (path.charAt(0) != '/')
                path = luaDir + "/" + path;

            // 检查文件是否存在
            File srcFile = new File(path);
            if (!srcFile.exists()) {
                if (new File(path + ".dex").exists())
                    path += ".dex";
                else if (new File(path + ".jar").exists())
                    path += ".jar";
                else if (isMergedIntoApk(srcFile)) {
                    // 该 dex 已被构建期合并进宿主 APK 的 classes*.dex:
                    // 不再以"独立文件"方式加载,直接用宿主 APK 作为类源。
                    LuaDexClassLoader host = loadApp(mContext.getContext().getPackageName());
                    if (host == null)
                        throw new LuaException(path + " not found(且宿主 APK 类加载器不可用)");
                    if (!dexList.contains(host))
                        dexList.add(host);
                    return host;
                } else
                    throw new LuaException(path + " not found");
                srcFile = new File(path);
            }

            // Android 14+ 需要特殊处理
            String finalPath = path;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) { // API 34
                // Android 14+：文件必须是只读的
                finalPath = prepareFileForAndroid14(srcFile);
            }

            String id = LuaUtil.getFileMD5(finalPath);
            if (id != null && id.equals("0"))
                id = name;
            dex = dexCache.get(id);

            if (dex == null) {
                dex = new LuaDexClassLoader(finalPath, odexDir,
                        LuaApplication.getInstance().getApplicationInfo().nativeLibraryDir,
                        mContext.getContext().getClassLoader());
                dexCache.put(id, dex);
            }
        }

        if (!dexList.contains(dex)) {
            dexList.add(dex);
            String dexPath = dex.getDexPath();
            if (dexPath.endsWith(".jar"))
                loadResources(dexPath);
        }
        return dex;
    }

    /**
     * 判断一个**不存在的** dex 路径是否属于"已被构建期合并进 APK"的那批。
     *
     * <p>只认清单里的文件名,且要求清单文件与目标在同一个目录(即项目 `libs/`),
     * 避免把用户在别处删掉的文件误判成"已合并"而静默吞掉错误。
     */
    private boolean isMergedIntoApk(File missing) {
        try {
            java.util.Set<String> names = mergedDexNames();
            if (names.isEmpty())
                return false;
            File parent = missing.getParentFile();
            if (parent == null)
                return false;
            if (!new File(parent, MERGED_DEX_MARKER).isFile())
                return false;
            return names.contains(missing.getName());
        } catch (Throwable t) {
            return false;
        }
    }

    /** 读取并缓存合并清单;文件不存在时返回空集。 */
    private java.util.Set<String> mergedDexNames() {
        if (mergedDexNames != null)
            return mergedDexNames;
        java.util.HashSet<String> set = new java.util.HashSet<String>();
        try {
            File marker = new File(luaDir + "/libs/" + MERGED_DEX_MARKER);
            if (marker.isFile()) {
                // 用 BufferedReader 而不是 java.nio.file.Files:后者要 API 26,
                // 本项目 minSdk 24,直接调会在 24/25 上 NoSuchMethodError。
                java.io.BufferedReader reader = new java.io.BufferedReader(
                        new java.io.InputStreamReader(
                                new java.io.FileInputStream(marker), java.nio.charset.StandardCharsets.UTF_8));
                try {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        String name = line.trim();
                        if (!name.isEmpty())
                            set.add(name);
                    }
                } finally {
                    reader.close();
                }
            }
        } catch (Throwable t) {
            // 读不到清单就当作"没有合并过",宁可报 not found 也不要静默放行
        }
        mergedDexNames = set;
        return set;
    }

    /**
     * Android 14+ 特殊处理：确保文件是只读的
     */
    private String prepareFileForAndroid14(File srcFile) throws LuaException {
        try {
            // 检查文件是否在外部存储中
            if (isInExternalStorage(srcFile)) {
                // 复制到私有目录
                return copyToPrivateDirWithReadOnly(srcFile);
            } else {
                // 文件已经在私有目录，确保是只读的
                if (srcFile.exists() && srcFile.canWrite()) {
                    srcFile.setReadOnly();
                }
                return srcFile.getAbsolutePath();
            }
        } catch (Exception e) {
            throw new LuaException("Failed to prepare file for Android 14: " + e.getMessage());
        }
    }

    /**
     * 检查文件是否在外部存储（可写的公共目录）中
     */
    private boolean isInExternalStorage(File file) {
        try {
            if (Environment.isExternalStorageRemovable()) {
                return false;
            }

            String filePath = file.getAbsolutePath();
            String[] externalPaths = {
                    Environment.getExternalStorageDirectory().getAbsolutePath(),
                    "/sdcard",
                    "/storage/emulated",
                    "/mnt/sdcard"
            };

            for (String externalPath : externalPaths) {
                if (filePath.startsWith(externalPath)) {
                    return true;
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return false;
    }

    /**
     * 将文件复制到应用私有目录并设置为只读（Android 14+ 安全模式）
     */
    private String copyToPrivateDirWithReadOnly(File srcFile) throws LuaException, IOException {
        // 创建私有目录（如果不存在）
        File dir = new File(privateLibsDir);
        if (!dir.exists()) {
            if (!dir.mkdirs()) {
                throw new LuaException("Failed to create directory: " + privateLibsDir);
            }
        }

        // 创建目标文件路径（保持文件名）
        String fileName = srcFile.getName();
        File destFile = new File(dir, fileName);

        // 如果文件已存在，检查是否需要更新
        if (destFile.exists()) {
            // 检查文件大小和MD5是否相同
            long srcSize = srcFile.length();
            long destSize = destFile.length();

            if (srcSize == destSize) {
                // 文件大小相同，检查MD5
                String srcMd5 = LuaUtil.getFileMD5(srcFile.getAbsolutePath());
                String destMd5 = LuaUtil.getFileMD5(destFile.getAbsolutePath());

                if (srcMd5 != null && srcMd5.equals(destMd5)) {
                    // 文件相同，确保文件是只读的
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        destFile.setReadOnly();
                    }
                    return destFile.getAbsolutePath();
                }
            }

            // 文件不同或无法获取MD5，删除旧文件
            if (!destFile.delete()) {
                // 如果删除失败，可以尝试重命名旧文件
                File oldFile = new File(dir, fileName + ".old." + System.currentTimeMillis());
                destFile.renameTo(oldFile);
            }
        }

        // 根据文档要求，在写入前将文件设置为只读（避免竞态条件）
        // 先创建空文件并设置为只读
        destFile.createNewFile();
        destFile.setReadOnly();

        // 但是，我们需要写入文件内容，所以需要重新打开为可写
        // 创建一个临时文件写入，然后重命名
        File tempFile = new File(dir, fileName + ".tmp." + System.currentTimeMillis());

        try {
            // 复制文件到临时文件
            LuaUtil.copyFile(srcFile.getAbsolutePath(), tempFile.getAbsolutePath());

            // 验证复制是否成功
            if (!tempFile.exists()) {
                throw new LuaException("Failed to create temporary file");
            }

            long srcSize = srcFile.length();
            long tempSize = tempFile.length();
            if (srcSize != tempSize) {
                throw new LuaException("File size mismatch (source: " + srcSize + ", temp: " + tempSize + ")");
            }

            // 删除只读的空文件
            destFile.delete();

            // 将临时文件重命名为目标文件
            if (!tempFile.renameTo(destFile)) {
                throw new LuaException("Failed to rename temporary file to destination");
            }

            // 设置目标文件为只读
            destFile.setReadOnly();

            // 验证最终文件
            if (!destFile.exists()) {
                throw new LuaException("Destination file does not exist after rename");
            }

            return destFile.getAbsolutePath();

        } finally {
            // 清理临时文件
            if (tempFile.exists()) {
                tempFile.delete();
            }
        }
    }

    public void loadResources(String path) {
        try {
            AssetManager assetManager = AssetManager.class.newInstance();
            Method addAssetPath = assetManager.getClass().getMethod("addAssetPath", String.class);
            int ok = (int) addAssetPath.invoke(assetManager, path);
            if (ok == 0)
                return;
            mAssetManager = assetManager;
            Resources superRes = mContext.getContext().getResources();
            mResources = new LuaResources(mAssetManager, superRes.getDisplayMetrics(),
                    superRes.getConfiguration());
            mResources.setSuperResources(superRes);
            mTheme = mResources.newTheme();
            mTheme.setTo(mContext.getContext().getTheme());
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public AssetManager getAssets() {
        return mAssetManager;
    }

    public Resources getResources() {
        return mResources;
    }

    /**
     * 清理私有目录中的旧文件
     */
    public void cleanupOldFiles() {
        try {
            File dir = new File(privateLibsDir);
            if (!dir.exists() || !dir.isDirectory()) {
                return;
            }

            File[] files = dir.listFiles();
            if (files == null) {
                return;
            }

            // 清理超过30天的文件
            long cutoff = System.currentTimeMillis() - (30L * 24L * 60L * 60L * 1000L);

            for (File file : files) {
                // 不清理正在使用的文件
                if (file.lastModified() < cutoff) {
                    // 检查是否是.tmp文件或者.old文件
                    if (file.getName().contains(".tmp.") || file.getName().contains(".old.")) {
                        file.delete();
                    }
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }
}
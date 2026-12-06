/*
 * $Id: LuaState.java,v 1.9 2006/12/22 14:06:40 thiago Exp $
 * Copyright (C) 2003-2007 Kepler Project.
 *
 * Permission is hereby granted, free of charge, to any person obtaining
 * a copy of this software and associated documentation files (the
 * "Software"), to deal in the Software without restriction, including
 * without limitation the rights to use, copy, modify, merge, publish,
 * distribute, sublicense, and/or sell copies of the Software, and to
 * permit persons to whom the Software is furnished to do so, subject to
 * the following conditions:
 *
 * The above copyright notice and this permission notice shall be
 * included in all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND,
 * EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF
 * MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT.
 * IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY
 * CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT,
 * TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE
 * SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */

package com.luajava;


import android.annotation.SuppressLint;
import android.util.Log;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

/**
 * LuaState if the main class of LuaJava for the Java developer.
 * LuaState is a mapping of most of Lua's C API functions.
 * LuaState also provides many other functions that will be used to manipulate
 * objects between Lua and Java.
 *
 * @author Thiago Ponte
 */
public class LuaState {

    private final static String LUAJAVA_LIB = "luajava";

    final public static int LUAI_MAXSTACK = 1000000;
    final public static int LUA_REGISTRYINDEX = -LUAI_MAXSTACK - 1000;

    final public static int LUA_RIDX_MAINTHREAD = 1;
    final public static int LUA_RIDX_GLOBALS = 2;
    final public static int LUA_RIDX_LAST = LUA_RIDX_GLOBALS;

    final public static int LUA_TNONE = -1;
    final public static int LUA_TNIL = 0;
    final public static int LUA_TBOOLEAN = 1;
    final public static int LUA_TLIGHTUSERDATA = 2;
    final public static int LUA_TNUMBER = 3;
    final public static int LUA_TSTRING = 4;
    final public static int LUA_TTABLE = 5;
    final public static int LUA_TFUNCTION = 6;
    final public static int LUA_TUSERDATA = 7;
    final public static int LUA_TTHREAD = 8;
    final public static int LUA_TINTEGER = 9;

    /**
     * Specifies that an unspecified (multiple) number of return arguments
     * will be returned by a call.
     */
    final public static int LUA_MULTRET = -1;


    /**
     *
     */
    final public static int LUA_YIELD = 1;
    /*
     * error codes for `lua_load' and `lua_pcall'
     */
    /**
     * a runtime error.
     */
    final public static int LUA_ERRRUN = 2;

    /**
     * syntax error during pre-compilation.
     */
    final public static int LUA_ERRSYNTAX = 3;

    /**
     * memory allocation error. For such errors, Lua does not call
     * the error handler function.
     */
    final public static int LUA_ERRMEM = 4;

    /**
     * error while running the error handler function.
     */
    final public static int LUA_ERRGCMM = 5;
    final public static int LUA_ERRERR = 6;

    final public static int LUA_OPEQ = 0;
    final public static int LUA_OPLT = 1;
    final public static int LUA_OPLE = 2;


    /**
     * Opens the library containing the luajava API
     */
    static {
        System.loadLibrary(LUAJAVA_LIB);
    }

    /**
     * 设置字节码签名标识(用于替换默认的 "LuaForge-Studio")。
     *
     * <p>签名决定"什么字节序列被认作本 VM 的字节码"。默认值是
     * {@code "LuaForge-Studio"},构建产物可以换成项目名,让字节码头不再
     * 暴露 IDE 的名字。
     *
     * <p><b>必须在 dump 之前调用</b>,且同一个 VM 实例的 dump 与 load 要用
     * 同一个标识 —— 否则自己写出的字节码自己读不回来。
     *
     * <p>首字节固定为 ESC,本方法只替换 ESC 之后的部分,因此不影响
     * "是否为字节码"的判定(那个判定依赖 ESC 不是合法源码首字符)。
     *
     * @param body 新的签名体(不含 ESC);null 或空串恢复默认
     */
    public static void setBytecodeSignature(String body) {
        _setBytecodeSignature(body);
    }

    private static native void _setBytecodeSignature(String body);

    private long luaState;

    //private long stateId;

    protected LuaState() {
        luaState = _newstate();
        //openLuajava(stateId);
        //this.stateId = luaState.getPeer();
    }

    /**
     * Receives a existing state and initializes it
     *
     * @param luaState
     */
    protected LuaState(long luaState) {
        this.luaState = luaState;
        LuaStateFactory.insertLuaState(this);
        //openLuajava(stateId);
    }

    /**
     * Closes state and removes the object from the LuaStateFactory.
     *
     * <p><b>必须幂等。</b> 本方法末尾会把 {@code luaState} 置 0,若不加守卫,
     * 第二次进入就会把 0 当作 native 指针传给 {@code _close(0)}:
     * JNI 侧 {@code getStateFromCPtr} 会把它强转成 {@code lua_State*}(NULL),
     * 紧接着 {@code pushJNIEnv} 对该指针调用 {@code lua_pushstring} ——
     * 直接 SIGSEGV。<b>native 崩溃不受 Java 的 try/catch 约束</b>,进程当场消失,
     * 外部看到的就是"运行一段时间后自己重启"。
     *
     * <p>二次关闭的路径是真实存在的:{@code LuaActivity.onDestroy} 等生命周期
     * 终点现在会显式 close 一次(修 LuaState 泄漏),之后 wrapper 变为不可达,
     * {@link #finalize()} 的兜底还会再 close 一次。
     */
    public synchronized void close() {
        // 幂等守卫:已关闭(或关闭进行中)时直接返回,绝不把 0 传给 native。
        if (luaState == 0) {
            return;
        }
        long ptr = luaState;
        // 先置 0 再释放:释放过程中若触发回调再次进入 close(),也不会重复释放。
        luaState = 0;
        // 带归属校验的摘除:同一指针可能存在多个 wrapper(见 removeLuaState(long, LuaState))
        LuaStateFactory.removeLuaState(ptr, this);
        _close(ptr);
        javaObjectGcList.clear();
        javaObjectMap.clear();
    }

    /**
     * 终结器兜底。
     *
     * <p><b>这里每一行都不能抛,也不能让 native 崩溃。</b> finalize() 跑在
     * {@code FinalizerDaemon} 线程上,tombstone 里出现过这样一条:
     * <pre>
     *   #02 libluajava.so (Java_com_luajava_LuaState__1close+16)
     *   #05 base.vdex (com.luajava.LuaState.close+32)
     *   #07 base.vdex (com.luajava.LuaState.finalize+42)
     *   #08 libart.so (Daemons$FinalizerDaemon.doFinalize+288)
     *   signal 11 (SIGSEGV), fault addr 0x540
     * </pre>
     * 即在终结器里走到了 {@code _close()} —— 意味着这个 wrapper 的 {@code luaState}
     * 字段是**非 0**,但对应指针在 native 侧已经不可用。
     *
     * <p>两条必须守住的边界:
     * <ol>
     *   <li><b>日志不能读字段后拼字符串。</b> 原写法 {@code "finalize: " + luaState}
     *       在拿到 monitor 之前读字段,读到的是过期值,且日志本身没有任何诊断价值
     *       (崩溃之后也没人会去翻它)—— 删掉;</li>
     *   <li><b>catch 必须是 Throwable。</b> 原写法只 catch Exception,
     *       而 {@code close()} 内部的 native 调用失败可能表现为 Error;
     *       任何 Throwable 逃出 finalize() 都会被 ART 记为未捕获异常并终结进程。</li>
     * </ol>
     *
     * <p>注意本条<b>不能</b>消除已释放指针被二次 {@code lua_close} 的情形
     * (那属于 native 侧 use-after-free,Java 层看不到指针是否已失效);
     * 它的作用是保证终结器路径本身不再抛出逃逸异常。
     */
    @Override
    protected void finalize() {
        try {
            close();
        } catch (Throwable e) {
            System.err.println("Unable to release luaState: " + e);
        }
    }

    /**
     * Returns <code>true</code> if state is closed.
     */
    public synchronized boolean isClosed() {
        return luaState == 0;
    }

    /**
     * 取用于调用 native 的指针,已关闭则抛异常,而不是把 0 传下去。
     *
     * <p><b>为什么必须有这一层。</b>{@link #close()} 会把 {@code luaState} 置 0,
     * 但本类所有 native 调用点原本都是直接 {@code _xxx(checkedPtr(), ...)}。
     * 一旦某处在关闭之后仍被使用(跨线程回调、定时器、finalize、以及持有
     * LuaObject 的 Java 对象在页面销毁后才回调......),传下去的就是 0:
     * JNI 侧 {@code getStateFromCPtr} 会把 0 强转成 {@code lua_State*}(NULL),
     * 紧接着 {@code pushJNIEnv} 对该指针 {@code lua_pushstring} ——
     * <b>这是 native 段错误,Java 的 try/catch 拦不住,进程当场消失</b>,
     * 外部看到的就是"界面被强制关闭"或"自动重启",且拿不到任何 Java 堆栈。
     *
     * <p>改成抛 {@link IllegalStateException} 后,同一种误用变成可捕获、可上报的
     * Java 异常,至少能被 UncaughtExceptionHandler 记录成崩溃报告。
     *
     * <p><b>残留竞态(已知)</b>:本方法在进入 native 的 synchronized 之前读取指针,
     * 若另一线程恰在此刻完成 {@code close()},仍可能带着刚被释放的指针进入 native。
     * 彻底消除需要把「读指针 + 调 native」放进同一把监视器锁,涉及全部调用点的
     * 结构性改写;此处先消灭"已关闭后仍被调用"这一主要成因。
     */
    private long checkedPtr() {
        synchronized (this) {
            long p = luaState;
            if (p == 0) {
                throw new IllegalStateException("LuaState already closed");
            }
            return p;
        }
    }

    /**
     * Return the long representing the LuaState pointer
     *
     * @return long
     */
    public long getPointer() {
        return luaState;
    }

    /**
     * 崩溃诊断用:非同步读取原生指针字段,等价于 getPointer() 但不加锁。
     * 当某线程卡在 LuaState monitor 上(如 LuaObject.finalize 超时)时,
     * 崩溃采集线程若调用同步方法会自锁,故只做字段快照(允许读到过期值,供诊断即可)。
     */
    public long getPointerUnsafe() {
        return luaState;
    }

    private com.androlua.LuaContext mContext;

    public void pushContext(com.androlua.LuaContext context) {
        mContext = context;
        pushString("_LuaContext");
        pushJavaObject(context);
        setTable(LUA_REGISTRYINDEX);
    }

    public com.androlua.LuaContext getContext() {
        return mContext;
    }

    /********************* Lua Native Interface *************************/

    private synchronized native long _newstate();

    private synchronized native void _close(long ptr);

    private synchronized native long _newthread(long ptr);

    // Stack manipulation
    private synchronized native int _getTop(long ptr);

    private synchronized native void _setTop(long ptr, int idx);

    private synchronized native void _pushValue(long ptr, int idx);

    private synchronized native void _rotate(long ptr, int idx, int n);

    private synchronized native void _copy(long ptr, int fromidx, int toidx);

    private synchronized native void _remove(long ptr, int idx);

    private synchronized native void _insert(long ptr, int idx);

    private synchronized native void _replace(long ptr, int idx);

    private synchronized native int _checkStack(long ptr, int sz);

    private synchronized native void _xmove(long from, long to, int n);

    // Access functions
    private synchronized native int _isNumber(long ptr, int idx);

    private synchronized native int _isInteger(long ptr, int idx);

    private synchronized native int _isString(long ptr, int idx);

    private synchronized native int _isCFunction(long ptr, int idx);

    private synchronized native int _isUserdata(long ptr, int idx);

    private synchronized native int _type(long ptr, int idx);

    private synchronized native String _typeName(long ptr, int tp);

    private synchronized native int _equal(long ptr, int idx1, int idx2);

    private synchronized native int _compare(long ptr, int idx1, int idx2, int op);

    private synchronized native int _rawequal(long ptr, int idx1, int idx2);

    private synchronized native int _lessThan(long ptr, int idx1, int idx2);

    private synchronized native double _toNumber(long ptr, int idx);

    private synchronized native long _toInteger(long ptr, int idx);

    private synchronized native int _toBoolean(long ptr, int idx);

    private synchronized native byte[] _toString(long ptr, int idx);

    private synchronized native byte[] _toBuffer(long ptr, int idx);

    private synchronized native int _objlen(long ptr, int idx);

    private synchronized native int _rawlen(long ptr, int idx);

    private synchronized native long _toThread(long ptr, int idx);

    // Push functions
    private synchronized native void _pushNil(long ptr);

    private synchronized native void _pushNumber(long ptr, double number);

    private synchronized native void _pushInteger(long ptr, long integer);

    private synchronized native void _pushString(long ptr, String str);

    private synchronized native void _pushLString(long ptr, byte[] bytes, int n);

    private synchronized native void _pushBoolean(long ptr, int bool);

    // Get functions
    private synchronized native int _getTable(long ptr, int idx);

    private synchronized native int _getField(long ptr, int idx, String k);

    private synchronized native int _getI(long ptr, int idx, long n);

    private synchronized native int _rawGet(long ptr, int idx);

    private synchronized native int _rawGetI(long ptr, int idx, long n);

    private synchronized native void _createTable(long ptr, int narr, int nrec);

    private synchronized native int _getMetaTable(long ptr, int idx);

    private synchronized native int _getUserValue(long ptr, int idx);

    // Set functions
    private synchronized native void _setTable(long ptr, int idx);

    private synchronized native void _setField(long ptr, int idx, String k);

    private synchronized native void _setI(long ptr, int idx, long n);

    private synchronized native void _rawSet(long ptr, int idx);

    private synchronized native void _rawSetI(long ptr, int idx, long n);

    private synchronized native int _setMetaTable(long ptr, int idx);

    private synchronized native void _setUserValue(long ptr, int idx);

    private synchronized native void _call(long ptr, int nArgs, int nResults);

    private synchronized native int _pcall(long ptr, int nArgs, int Results, int errFunc);

    // Coroutine Functions
    private synchronized native int _yield(long ptr, int nResults);

    private synchronized native int _resume(long ptr, long from, int nargs);

    private synchronized native int _status(long ptr);

    private synchronized native int _isYieldable(long ptr);

    // Gargabe Collection Functions
    final public static int LUA_GCSTOP = 0;
    final public static int LUA_GCRESTART = 1;
    final public static int LUA_GCCOLLECT = 2;
    final public static int LUA_GCCOUNT = 3;
    final public static int LUA_GCCOUNTB = 4;
    final public static int LUA_GCSTEP = 5;
    final public static int LUA_GCSETPAUSE = 6;
    final public static int LUA_GCSETSTEPMUL = 7;

    private synchronized native int _gc(long ptr, int what, int data);

    // Miscellaneous Functions
    private synchronized native int _error(long ptr);

    private synchronized native int _next(long ptr, int idx);

    private synchronized native void _concat(long ptr, int n);

    // Some macros
    private synchronized native void _pop(long ptr, int n);

    private synchronized native void _newTable(long ptr);

    private synchronized native int _strlen(long ptr, int idx);

    private synchronized native int _isFunction(long ptr, int idx);

    private synchronized native int _isTable(long ptr, int idx);

    private synchronized native int _isNil(long ptr, int idx);

    private synchronized native int _isBoolean(long ptr, int idx);

    private synchronized native int _isThread(long ptr, int idx);

    private synchronized native int _isNone(long ptr, int idx);

    private synchronized native int _isNoneOrNil(long ptr, int idx);

    private synchronized native void _pushGlobalTable(long ptr);

    private synchronized native void _setGlobal(long ptr, String name);

    private synchronized native int _getGlobal(long ptr, String name);


    // LuaLibAux
    private synchronized native int _LdoFile(long ptr, String fileName);

    private synchronized native int _LdoString(long ptr, String string);
    //private synchronized native int _doBuffer(long ptr, byte[] buff, long sz, String n);

    private synchronized native int _LgetMetaField(long ptr, int obj, String e);

    private synchronized native int _LcallMeta(long ptr, int obj, String e);

    private synchronized native int _LargError(long ptr, int numArg, String extraMsg);

    private synchronized native String _LcheckString(long ptr, int numArg);

    private synchronized native String _LoptString(long ptr, int numArg, String def);

    private synchronized native double _LcheckNumber(long ptr, int numArg);

    private synchronized native double _LoptNumber(long ptr, int numArg, double def);

    private synchronized native int _LcheckInteger(long ptr, int numArg);

    private synchronized native int _LoptInteger(long ptr, int numArg, int def);

    private synchronized native void _LcheckStack(long ptr, int sz, String msg);

    private synchronized native void _LcheckType(long ptr, int nArg, int t);

    private synchronized native void _LcheckAny(long ptr, int nArg);

    private synchronized native int _LnewMetatable(long ptr, String tName);

    private synchronized native void _LgetMetatable(long ptr, String tName);

    private synchronized native void _Lwhere(long ptr, int lvl);

    private synchronized native int _Lref(long ptr, int t);

    private synchronized native void _LunRef(long ptr, int t, int ref);

    private synchronized native int _LloadFile(long ptr, String fileName);

    private synchronized native int _LloadBuffer(long ptr, byte[] buff, long sz, String name);

    private synchronized native int _LloadString(long ptr, String s);

    private synchronized native String _Lgsub(long ptr, String s, String p, String r);

    private synchronized native byte[] _LtoString(long ptr, int idx);

    private synchronized native String _getUpValue(long ptr, int funcindex, int n);

    private synchronized native String _setUpValue(long ptr, int funcindex, int n);

    private synchronized native byte[] _dump(long ptr, int funcindex);

    private synchronized native void _openBase(long ptr);

    private synchronized native void _openTable(long ptr);

    private synchronized native void _openIo(long ptr);

    private synchronized native void _openOs(long ptr);

    private synchronized native void _openString(long ptr);

    private synchronized native void _openMath(long ptr);

    private synchronized native void _openDebug(long ptr);

    private synchronized native void _openPackage(long ptr);

    private synchronized native void _openLibs(long ptr);

    // Java Interface -----------------------------------------------------

    public LuaState newThread() {
        synchronized (this) {
            LuaState l = new LuaState(_newthread(checkedPtr()));
            LuaStateFactory.insertLuaState(l);
            return l;
        }
    }

    // STACK MANIPULATION

    public int getTop() {
        synchronized (this) {
            return _getTop(checkedPtr());
        }
    }

    public void setTop(int idx) {
        synchronized (this) {
            _setTop(checkedPtr(), idx);
        }
    }

    public void pushValue(int idx) {
        synchronized (this) {
            _pushValue(checkedPtr(), idx);
        }
    }

    public void rotate(int idx, int n) {
        synchronized (this) {
            _rotate(checkedPtr(), idx, n);
        }
    }

    public void copy(int fromidx, int toidx) {
        synchronized (this) {
            _copy(checkedPtr(), fromidx, toidx);
        }
    }

    public void remove(int idx) {
        synchronized (this) {
            _remove(checkedPtr(), idx);
        }
    }

    public void insert(int idx) {
        synchronized (this) {
            _insert(checkedPtr(), idx);
        }
    }

    public void replace(int idx) {
        synchronized (this) {
            _replace(checkedPtr(), idx);
        }
    }

    public int checkStack(int sz) {
        synchronized (this) {
            return _checkStack(checkedPtr(), sz);
        }
    }

    public void xmove(LuaState to, int n) {
        synchronized (this) {
            _xmove(checkedPtr(), to.luaState, n);
        }
    }

    // ACCESS FUNCTION

    public boolean isNumber(int idx) {
        synchronized (this) {
            return (_isNumber(checkedPtr(), idx) != 0);
        }
    }

    public boolean isInteger(int idx) {
        synchronized (this) {
            return (_isInteger(checkedPtr(), idx) != 0);
        }
    }

    public boolean isString(int idx) {
        synchronized (this) {
            return (_isString(checkedPtr(), idx) != 0);
        }
    }

    public boolean isFunction(int idx) {
        synchronized (this) {
            return (_isFunction(checkedPtr(), idx) != 0);
        }
    }

    public boolean isCFunction(int idx) {
        synchronized (this) {
            return (_isCFunction(checkedPtr(), idx) != 0);
        }
    }

    public boolean isUserdata(int idx) {
        synchronized (this) {
            return (_isUserdata(checkedPtr(), idx) != 0);
        }
    }

    public boolean isTable(int idx) {
        synchronized (this) {
            return (_isTable(checkedPtr(), idx) != 0);
        }
    }

    public boolean isBoolean(int idx) {
        synchronized (this) {
            return (_isBoolean(checkedPtr(), idx) != 0);
        }
    }

    public boolean isNil(int idx) {
        synchronized (this) {
            return (_isNil(checkedPtr(), idx) != 0);
        }
    }

    public boolean isThread(int idx) {
        synchronized (this) {
            return (_isThread(checkedPtr(), idx) != 0);
        }
    }

    public boolean isNone(int idx) {
        synchronized (this) {
            return (_isNone(checkedPtr(), idx) != 0);
        }
    }

    public boolean isNoneOrNil(int idx) {
        synchronized (this) {
            return (_isNoneOrNil(checkedPtr(), idx) != 0);
        }
    }

    public int type(int idx) {
        synchronized (this) {
            return _type(checkedPtr(), idx);
        }
    }

    public String typeName(int tp) {
        synchronized (this) {
            return _typeName(checkedPtr(), tp);
        }
    }

    public int equal(int idx1, int idx2) {
        synchronized (this) {
            return _equal(checkedPtr(), idx1, idx2);
        }
    }

    public int compare(int idx1, int idx2, int op) {
        synchronized (this) {
            return _compare(checkedPtr(), idx1, idx2, op);
        }
    }

    public int rawequal(int idx1, int idx2) {
        synchronized (this) {
            return _rawequal(checkedPtr(), idx1, idx2);
        }
    }

    public int lessThan(int idx1, int idx2) {
        synchronized (this) {
            return _lessThan(checkedPtr(), idx1, idx2);
        }
    }

    public double toNumber(int idx) {
        synchronized (this) {
            return _toNumber(checkedPtr(), idx);
        }
    }

    public long toInteger(int idx) {
        synchronized (this) {
            return _toInteger(checkedPtr(), idx);
        }
    }

    public boolean toBoolean(int idx) {
        synchronized (this) {
            return (_toBoolean(checkedPtr(), idx) != 0);
        }
    }

    public String toString(int idx) {
        synchronized (this) {
            return new String(_toString(checkedPtr(), idx));
        }
    }

    public byte[] toBuffer(int idx) {
        synchronized (this) {
            return _toBuffer(checkedPtr(), idx);
        }
    }

    public int strLen(int idx) {
        synchronized (this) {
            return _strlen(checkedPtr(), idx);
        }
    }

    public int objLen(int idx) {
        synchronized (this) {
            return _objlen(checkedPtr(), idx);
        }
    }

    public int rawLen(int idx) {
        synchronized (this) {
            return _rawlen(checkedPtr(), idx);
        }
    }

    public LuaState toThread(int idx) {
        synchronized (this) {
            return new LuaState(_toThread(checkedPtr(), idx));
        }
    }

    //PUSH FUNCTIONS

    public void pushNil() {
        synchronized (this) {
            _pushNil(checkedPtr());
        }
    }

    public void pushNumber(double db) {
        synchronized (this) {
            _pushNumber(checkedPtr(), db);
        }
    }

    public void pushInteger(long integer) {
        synchronized (this) {
            _pushInteger(checkedPtr(), integer);
        }
    }

    public void pushString(String str) {
        synchronized (this) {
            if (str == null)
                _pushNil(checkedPtr());
            else
                _pushString(checkedPtr(), str);
        }
    }

    public void pushString(byte[] bytes) {
        synchronized (this) {
            if (bytes == null)
                _pushNil(checkedPtr());
            else
                _pushLString(checkedPtr(), bytes, bytes.length);
        }
    }

    public void pushBoolean(boolean bool) {
        synchronized (this) {
            _pushBoolean(checkedPtr(), bool ? 1 : 0);
        }
    }

    // GET FUNCTIONS

    public int getTable(int idx) {
        synchronized (this) {
            return _getTable(checkedPtr(), idx);
        }
    }

    public int getField(int idx, String k) {
        synchronized (this) {
            return _getField(checkedPtr(), idx, k);
        }
    }

    public int getI(int idx, long n) {
        synchronized (this) {
            return _getI(checkedPtr(), idx, n);
        }
    }

    public int rawGet(int idx) {
        synchronized (this) {
            return _rawGet(checkedPtr(), idx);
        }
    }

    public int rawGetI(int idx, long n) {
        synchronized (this) {
            return _rawGetI(checkedPtr(), idx, n);
        }
    }

    public void createTable(int narr, int nrec) {
        synchronized (this) {
            _createTable(checkedPtr(), narr, nrec);
        }
    }

    public void newTable() {
        synchronized (this) {
            _newTable(checkedPtr());
        }
    }

    // if returns 0, there is no metatable
    public int getMetaTable(int idx) {
        synchronized (this) {
            return _getMetaTable(checkedPtr(), idx);
        }
    }

    public int getUserValue(int idx) {
        synchronized (this) {
            return _getUserValue(checkedPtr(), idx);
        }
    }

    // SET FUNCTIONS

    public void setTable(int idx) {
        synchronized (this) {
            _setTable(checkedPtr(), idx);
        }
    }

    public void setField(int idx, String k) {
        synchronized (this) {
            _setField(checkedPtr(), idx, k);
        }
    }

    public void setI(int idx, long n) {
        synchronized (this) {
            _setI(checkedPtr(), idx, n);
        }
    }

    public void rawSet(int idx) {
        synchronized (this) {
            _rawSet(checkedPtr(), idx);
        }
    }

    public void rawSetI(int idx, long n) {
        synchronized (this) {
            _rawSetI(checkedPtr(), idx, n);
        }
    }

    // if returns 0, cannot set the metatable to the given object
    public int setMetaTable(int idx) {
        synchronized (this) {
            return _setMetaTable(checkedPtr(), idx);
        }
    }

    public void setUserValue(int idx) {
        synchronized (this) {
            _setUserValue(checkedPtr(), idx);
        }
    }

    public void call(int nArgs, int nResults) {
        synchronized (this) {
            _call(checkedPtr(), nArgs, nResults);
        }
    }

    // returns 0 if ok of one of the error codes defined
    public int pcall(int nArgs, int nResults, int errFunc) {
        synchronized (this) {
            return _pcall(checkedPtr(), nArgs, nResults, errFunc);
        }
    }

    public int yield(int nResults) {
        synchronized (this) {
            return _yield(checkedPtr(), nResults);
        }
    }

    public int resume(LuaState from, int nArgs) {
        synchronized (this) {
            return _resume(checkedPtr(), from.getPointer(), nArgs);
        }
    }

    public int status() {
        synchronized (this) {
            return _status(checkedPtr());
        }
    }

    public int isYieldable() {
        synchronized (this) {
            return _isYieldable(checkedPtr());
        }
    }

    public int gc(int what, int data) {
        synchronized (this) {
            for (Integer i : javaObjectGcList) {
                javaObjectMap.remove(i);
                //Log.i("lua", "gc: "+i+";"+javaObjectMap.remove(i));
            }
            //Log.i("lua", "gc:2 "+javaObjectMap.size()+";"+javaObjectMap);
            javaObjectGcList.clear();
            return _gc(checkedPtr(), what, data);
        }
    }

    public int next(int idx) {
        synchronized (this) {
            return _next(checkedPtr(), idx);
        }
    }

    public int error() {
        synchronized (this) {
            return _error(checkedPtr());
        }
    }

    public void concat(int n) {
        synchronized (this) {
            _concat(checkedPtr(), n);
        }
    }


    // FUNCTION FROM lauxlib
    // returns 0 if ok
    public int LdoFile(String fileName) {
        synchronized (this) {
            return _LdoFile(checkedPtr(), fileName);
        }
    }

    // returns 0 if ok
    public int LdoString(String str) {
        synchronized (this) {
            return _LdoString(checkedPtr(), str);
        }
    }

    public int LgetMetaField(int obj, String e) {
        synchronized (this) {
            return _LgetMetaField(checkedPtr(), obj, e);
        }
    }

    public int LcallMeta(int obj, String e) {
        synchronized (this) {
            return _LcallMeta(checkedPtr(), obj, e);
        }
    }


    public int LargError(int numArg, String extraMsg) {
        synchronized (this) {
            return _LargError(checkedPtr(), numArg, extraMsg);
        }
    }

    public String LcheckString(int numArg) {
        synchronized (this) {
            return _LcheckString(checkedPtr(), numArg);
        }
    }

    public String LoptString(int numArg, String def) {
        synchronized (this) {
            return _LoptString(checkedPtr(), numArg, def);
        }
    }

    public double LcheckNumber(int numArg) {
        synchronized (this) {
            return _LcheckNumber(checkedPtr(), numArg);
        }
    }

    public double LoptNumber(int numArg, double def) {
        synchronized (this) {
            return _LoptNumber(checkedPtr(), numArg, def);
        }
    }

    public int LcheckInteger(int numArg) {
        synchronized (this) {
            return _LcheckInteger(checkedPtr(), numArg);
        }
    }

    public int LoptInteger(int numArg, int def) {
        synchronized (this) {
            return _LoptInteger(checkedPtr(), numArg, def);
        }
    }

    public void LcheckStack(int sz, String msg) {
        synchronized (this) {
            _LcheckStack(checkedPtr(), sz, msg);
        }
    }

    public void LcheckType(int nArg, int t) {
        synchronized (this) {
            _LcheckType(checkedPtr(), nArg, t);
        }
    }

    public void LcheckAny(int nArg) {
        synchronized (this) {
            _LcheckAny(checkedPtr(), nArg);
        }
    }

    public int LnewMetatable(String tName) {
        synchronized (this) {
            return _LnewMetatable(checkedPtr(), tName);
        }
    }

    public void LgetMetatable(String tName) {
        synchronized (this) {
            _LgetMetatable(checkedPtr(), tName);
        }
    }

    public void Lwhere(int lvl) {
        synchronized (this) {
            _Lwhere(checkedPtr(), lvl);
        }
    }

    public int Lref(int t) {
        synchronized (this) {
            return _Lref(checkedPtr(), t);
        }
    }

    public void LunRef(int t, int ref) {
        synchronized (this) {
            _LunRef(checkedPtr(), t, ref);
        }
    }

    /**
     * 载入 Lua 源文件。
     *
     * <p>首次加载若报<b>语法错误</b>,会用 {@link com.luaforge.studio.lua.LuaSugar}
     * 把 `name = value` 形式的命名参数改写为表构造后重试一次。合法源码不受影响
     * (只在本来就是语法错误时才走改写),预编译字节码也不改写。
     */
    public int LloadFile(String fileName) {
        synchronized (this) {
            int ok = _LloadFile(checkedPtr(), fileName);
            if (ok != LUA_ERRSYNTAX) {
                return ok;
            }
            byte[] sugar = com.luaforge.studio.lua.LuaSugar.rewriteFile(fileName);
            if (sugar == null) {
                return ok;
            }
            // 丢弃上一次的语法错误信息,避免重试后栈上残留
            pop(1);
            return _LloadBuffer(checkedPtr(), sugar, sugar.length, fileName);
        }
    }

    /**
     * 载入 Lua 源码字符串,失败时按语法糖重试一次。见 {@link #LloadFile(String)}。
     */
    public int LloadString(String s) {
        synchronized (this) {
            int ok = _LloadString(checkedPtr(), s);
            if (ok != LUA_ERRSYNTAX || s == null) {
                return ok;
            }
            String sugar = com.luaforge.studio.lua.LuaSugar.rewrite(s);
            if (sugar == null) {
                return ok;
            }
            pop(1);
            return _LloadString(checkedPtr(), sugar);
        }
    }

    /**
     * 载入 Lua 源码缓冲区,失败时按语法糖重试一次。见 {@link #LloadFile(String)}。
     */
    public int LloadBuffer(byte[] buff, String name) {
        synchronized (this) {
            int ok = _LloadBuffer(checkedPtr(), buff, buff.length, name);
            if (ok != LUA_ERRSYNTAX) {
                return ok;
            }
            byte[] sugar = com.luaforge.studio.lua.LuaSugar.rewriteBytes(buff);
            if (sugar == null) {
                return ok;
            }
            pop(1);
            return _LloadBuffer(checkedPtr(), sugar, sugar.length, name);
        }
    }

    public String Lgsub(String s, String p, String r) {
        synchronized (this) {
            return _Lgsub(checkedPtr(), s, p, r);
        }
    }

    public String LtoString(int idx) {
        synchronized (this) {
            return new String(_LtoString(checkedPtr(), idx));
        }
    }

    public String getUpValue(int funcindex, int n) {
        synchronized (this) {
            return _getUpValue(checkedPtr(), funcindex, n);
        }
    }

    public String setUpValue(int funcindex, int n) {
        synchronized (this) {
            return _setUpValue(checkedPtr(), funcindex, n);
        }
    }

    public byte[] dump(int funcindex) {
        synchronized (this) {
            return _dump(checkedPtr(), funcindex);
        }
    }

    //IMPLEMENTED C MACROS

    public void pop(int n) {
        synchronized (this) {
            //setTop(- (n) - 1);
            _pop(checkedPtr(), n);
        }
    }


    public synchronized void pushGlobalTable() {
        _pushGlobalTable(checkedPtr());
    }

    public synchronized int getGlobal(String global) {
        return _getGlobal(checkedPtr(), global);
    }

    public synchronized void setGlobal(String name) {
        _setGlobal(checkedPtr(), name);
    }

    // Functions to open lua libraries
    public void openBase() {
        synchronized (this) {
            _openBase(checkedPtr());
        }
    }

    public void openTable() {
        synchronized (this) {
            _openTable(checkedPtr());
        }
    }

    public void openIo() {
        synchronized (this) {
            _openIo(checkedPtr());
        }
    }

    public void openOs() {
        synchronized (this) {
            _openOs(checkedPtr());
        }
    }

    public void openString() {
        synchronized (this) {
            _openString(checkedPtr());
        }
    }

    public void openMath() {
        synchronized (this) {
            _openMath(checkedPtr());
        }
    }

    public void openDebug() {
        synchronized (this) {
            _openDebug(checkedPtr());
        }
    }

    public void openPackage() {
        synchronized (this) {
            _openPackage(checkedPtr());
        }
    }

    public void openLibs() {
        synchronized (this) {
            _openLibs(checkedPtr());
            _openLuajava(checkedPtr());
            pushPrimitive();
        }
    }


    /********************** Luajava API Library **********************/

    /**
     * Initializes lua State to be used by luajava
     *
     * @param stateId
     */
    private synchronized native void _openLuajava(long stateId);

    /**
     * Gets a Object from a userdata
     *
     * @param L
     * @param idx index of the lua stack
     * @return Object
     */
    private synchronized native int _getObjectFromUserdata(long L, int idx) throws LuaException;

    /**
     * Returns whether a userdata contains a Java Object
     *
     * @param L
     * @param idx index of the lua stack
     * @return boolean
     */
    private synchronized native boolean _isObject(long L, int idx);

    /**
     * Pushes a Java Object into the state stack
     *
     * @param L
     * @param idx
     */
    private synchronized native void _pushJavaObject(long L, String name, int idx, boolean isclass);

    /**
     * Pushes a JavaFunction into the state stack
     *
     * @param L
     * @param func
     */
    private synchronized native void _pushJavaFunction(long L, JavaFunction func) throws LuaException;

    /**
     * Returns whether a userdata contains a Java Function
     *
     * @param L
     * @param idx index of the lua stack
     * @return boolean
     */
    private synchronized native boolean _isJavaFunction(long L, int idx);

    public void openLuajava() {
        synchronized (this) {
            _openLuajava(checkedPtr());
            pushPrimitive();
            Pattern.compile("/(?:^|\\s)[\\u0780-\\u07BF]+?(?:\\s|$)/g");
        }
    }

    /**
     * Gets a Object from Lua
     *
     * @param idx index of the lua stack
     * @return Object
     * @throws LuaException if the lua object does not represent a java object.
     */
    public Object getObjectFromUserdata(int idx) throws LuaException {
        synchronized (this) {
            return getJavaObject(_getObjectFromUserdata(checkedPtr(), idx));
        }
    }

    /**
     * Tells whether a lua index contains a java Object
     *
     * @param idx index of the lua stack
     * @return boolean
     */
    public boolean isObject(int idx) {
        synchronized (this) {
            return _isObject(checkedPtr(), idx);
        }
    }

    /**
     * Pushes a Java Object into the lua stack.<br>
     * This function does not check if the object is from a class that could
     * be represented by a lua type. Eg: java.lang.String could be a lua string.
     *
     * @param obj Object to be pushed into lua
     */
    private int sIdx = 0;
    private static final AtomicInteger ssIdx = new AtomicInteger();
    @SuppressLint("UseSparseArrays")
    private final HashMap<Integer, Object> javaObjectMap = new HashMap<>();
    private final ArrayList<Integer> javaObjectGcList = new ArrayList<>();

    public void pushJavaObject(int idx, Object obj) {
        javaObjectMap.put(idx, obj);
    }

    public Object getJavaObject(int i) {
        return javaObjectMap.get(i);
    }

    public void removeJavaObject(int i) {
        javaObjectGcList.add(i);
        //javaObjectMap.remove(i);
    }

    public void pushJavaObject(Object obj) {
        synchronized (this) {

            if (obj == null) {
                pushNil();
                return;
            }
            int idx = sIdx++;
            /*int idx = 0;
            synchronized (ssIdx) {
                idx = ssIdx.addAndGet(1);
            }*/
            pushJavaObject(idx, obj);

            Class clazz;
            if (obj instanceof Class)
                clazz = (Class) obj;
            else
                clazz = obj.getClass();

            try {
                _pushJavaObject(checkedPtr(), clazz.getName(), idx, obj instanceof Class);
            } catch (Exception e) {
                e.printStackTrace();
            }

        }
    }

    /**
     * Pushes a JavaFunction into the state stack
     *
     * @param func
     */
    public void pushJavaFunction(JavaFunction func) throws LuaException {
        synchronized (this) {
            _pushJavaFunction(checkedPtr(), func);
        }
    }

    /**
     * Returns whether a userdata contains a Java Function
     *
     * @param idx index of the lua stack
     * @return boolean
     */
    public boolean isJavaFunction(int idx) {
        synchronized (this) {
            return _isJavaFunction(checkedPtr(), idx);
        }
    }

    /**
     * Pushes into the stack any object value.<br>
     * This function checks if the object could be pushed as a lua type, if not
     * pushes the java object.
     *
     * @param obj
     */
    public void pushObjectValue(Object obj) throws LuaException {
        if (obj == null) {
            pushNil();
        } else if (obj instanceof Boolean bool) {
            pushBoolean(bool);
        } else if (obj instanceof Long) {
            pushInteger((Long) obj);
        } else if (obj instanceof Integer) {
            pushInteger((Integer) obj);
        } else if (obj instanceof Short) {
            pushInteger((Short) obj);
        } else if (obj instanceof Character) {
            pushInteger((Character) obj);
        } else if (obj instanceof Byte) {
            pushInteger((Byte) obj);
        } else if (obj instanceof Float) {
            pushNumber((Float) obj);
        } else if (obj instanceof Double) {
            pushNumber((Double) obj);
        } else if (obj instanceof String) {
            pushString((String) obj);
        } else if (obj instanceof LuaString) {
            pushString(((LuaString) obj).toByteArray());
        } else if (obj instanceof JavaFunction func) {
            pushJavaFunction(func);
        } else if (obj instanceof LuaObject ref) {
            if (ref.getLuaState() == this)
                ref.push();
            else
                pushJavaObject(ref);
        } else {
            pushJavaObject(obj);
        }
    }

    /**
     * Function that returns a Java Object equivalent to the one in the given
     * position of the Lua Stack.
     *
     * @param idx Index in the Lua Stack
     * @return Java object equivalent to the Lua one
     */
    public synchronized Object toJavaObject(int idx) throws LuaException {
        Object obj = null;

        if (isBoolean(idx)) {
            obj = toBoolean(idx);
        } else if (type(idx) == LuaState.LUA_TSTRING) {
            obj = toString(idx);
        } else if (isFunction(idx)) {
            obj = getLuaObject(idx).getFunction();
        } else if (isTable(idx)) {
            obj = getLuaObject(idx).getTable();
        } else if (type(idx) == LuaState.LUA_TNUMBER) {
            if (isInteger(idx))
                obj = toInteger(idx);
            else
                obj = toNumber(idx);
        } else if (isUserdata(idx)) {
            if (isObject(idx)) {
                obj = getObjectFromUserdata(idx);
            } else {
                obj = getLuaObject(idx);
            }
        } else if (isNil(idx)) {
            obj = null;
        }

        return obj;
    }

    /**
     * Creates a reference to an object in the variable globalName
     *
     * @param globalName
     * @return LuaObject
     */
    public LuaObject getLuaObject(String globalName) {
        pushGlobalTable();
        pushString(globalName);
        rawGet(-2);
        LuaObject obj = getLuaObject(-1);
        pop(2);
        return obj;
        //return new LuaObject(this, globalName);
    }

    /**
     * Creates a reference to an object inside another object
     *
     * @param parent The Lua Table or Userdata that contains the Field.
     * @param name   The name that index the field
     * @return LuaObject
     * @throws LuaException if parent is not a table or userdata
     */
    public LuaObject getLuaObject(LuaObject parent, String name)
            throws LuaException {
        return new LuaObject(parent, name);
    }

    /**
     * This constructor creates a LuaObject from a table that is indexed by a number.
     *
     * @param parent The Lua Table or Userdata that contains the Field.
     * @param name   The name (number) that index the field
     * @return LuaObject
     * @throws LuaException When the parent object isn't a Table or Userdata
     */
    public LuaObject getLuaObject(LuaObject parent, Number name)
            throws LuaException {
        return new LuaObject(parent, name);
    }

    /**
     * This constructor creates a LuaObject from a table that is indexed by any LuaObject.
     *
     * @param parent The Lua Table or Userdata that contains the Field.
     * @param name   The name (LuaObject) that index the field
     * @return LuaObject
     * @throws LuaException When the parent object isn't a Table or Userdata
     */
    public LuaObject getLuaObject(LuaObject parent, LuaObject name)
            throws LuaException {
        if (parent.getLuaState().getPointer() != luaState ||
                parent.getLuaState().getPointer() != name.getLuaState().getPointer())
            throw new LuaException("Object must have the same LuaState as the parent!");

        return new LuaObject(parent, name);
    }

    /**
     * Creates a reference to an object in the <code>index</code> position
     * of the stack
     *
     * @param index position on the stack
     * @return LuaObject
     */
    public LuaObject getLuaObject(int index) {
        if (isFunction(index))
            return new LuaFunction(this, index);
        else if (isTable(index))
            return new LuaTable(this, index);
        else
            return new LuaObject(this, index);
    }

    /**
     * When you call a function in lua, it may return a number, and the
     * number will be interpreted as a <code>Double</code>.<br>
     * This function converts the number into a type specified by
     * <code>retType</code>
     *
     * @param db      lua number to be converted
     * @param retType type to convert to
     * @return The converted number
     */
    public static Number convertLuaNumber(Double db, Class<?> retType) {
        // checks if retType is a primitive type
        if (retType.isPrimitive()) {
            if (retType == Integer.TYPE) {
                return db.intValue();
            } else if (retType == Long.TYPE) {
                return db.longValue();
            } else if (retType == Float.TYPE) {
                return db.floatValue();
            } else if (retType == Double.TYPE) {
                return db.doubleValue();
            } else if (retType == Byte.TYPE) {
                return db.byteValue();
            } else if (retType == Short.TYPE) {
                return db.shortValue();
            }
        } else if (Number.class.isAssignableFrom(retType)) {
            // Checks all possibilities of number types
            if (Integer.class.isAssignableFrom(retType)) {
                return Integer.valueOf(db.intValue());
            } else if (Long.class.isAssignableFrom(retType)) {
                return Long.valueOf(db.longValue());
            } else if (Float.class.isAssignableFrom(retType)) {
                return new Float(db.floatValue());
            } else if (Double.class.isAssignableFrom(retType)) {
                return db;
            } else if (Byte.class.isAssignableFrom(retType)) {
                return Byte.valueOf(db.byteValue());
            } else if (Short.class.isAssignableFrom(retType)) {
                return Short.valueOf(db.shortValue());
            }
        } else if (retType == Object.class) {
            return db;
        }

        // if all checks fail, return null
        return null;
    }

    public static Number convertLuaNumber(Long lg, Class<?> retType) {
        // checks if retType is a primitive type
        if (retType.isPrimitive()) {
            if (retType == Integer.TYPE) {
                return lg.intValue();
            } else if (retType == Long.TYPE) {
                return lg.longValue();
            } else if (retType == Float.TYPE) {
                return lg.floatValue();
            } else if (retType == Double.TYPE) {
                return lg.doubleValue();
            } else if (retType == Byte.TYPE) {
                return lg.byteValue();
            } else if (retType == Short.TYPE) {
                return lg.shortValue();
            }
        } else if (Number.class.isAssignableFrom(retType)) {
            // Checks all possibilities of number types
            if (Integer.class.isAssignableFrom(retType)) {
                return Integer.valueOf(lg.intValue());
            } else if (Long.class.isAssignableFrom(retType)) {
                return Long.valueOf(lg.longValue());
            } else if (Float.class.isAssignableFrom(retType)) {
                return new Float(lg.floatValue());
            } else if (Double.class.isAssignableFrom(retType)) {
                return lg;
            } else if (Byte.class.isAssignableFrom(retType)) {
                return Byte.valueOf(lg.byteValue());
            } else if (Short.class.isAssignableFrom(retType)) {
                return Short.valueOf(lg.shortValue());
            }
        } else if (retType == Object.class) {
            return lg;
        }

        // if all checks fail, return null
        return null;
    }

    public void pushPrimitive() {
        pushJavaObject(Boolean.TYPE);
        setGlobal("boolean");
        pushJavaObject(Byte.TYPE);
        setGlobal("byte");
        pushJavaObject(Character.TYPE);
        setGlobal("char");
        pushJavaObject(Short.TYPE);
        setGlobal("short");
        pushJavaObject(Integer.TYPE);
        setGlobal("int");
        pushJavaObject(Long.TYPE);
        setGlobal("long");
        pushJavaObject(Float.TYPE);
        setGlobal("float");
        pushJavaObject(Double.TYPE);
        setGlobal("double");
    }

    public LuaFunction getFunction(String name) {
        LuaObject obj = getLuaObject(name);
        if (obj.isFunction())
            return obj.getFunction();
        return null;
    }

    public LuaFunction getFunction(int idx) {
        LuaObject obj = getLuaObject(idx);
        if (obj.isFunction())
            return obj.getFunction();
        return null;
    }
}

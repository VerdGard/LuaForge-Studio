/*
** lfcontainer.c —— LFC1 文件容器的 C 侧解封装。
**
** ## 为什么在 C 层做
**
** 容器加密作用在 assets 里的脚本文件本身。脚本被加载的路径有两条:
** `doFile`(luaL_loadfilex)与 `require`(searchpath + loadfilex)。两者
** 最终都走 luaL_loadfilex,所以在这里拦一次就覆盖全部,不必在 Lua 侧再挂
** searcher,也不用改 Java 的每个调用点。
**
** ## 与解密算法的关系
**
** 用 lfprotect.h 里现成的 ChaCha20 与反变换,与构建期(PayloadCrypto)和
** 运行期 Java 侧(PayloadDecryptor)逐字节等价 —— 三处共用同一套约定,
** 不引入第四份算法。
**
** 密钥流派生与 decrypt.c 相同:counter = segment ^ (seed * 0x9E3779B9)。
*/

#ifndef LF_CONTAINER_C
#define LF_CONTAINER_C

#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#include "lfprotect.h"

/* 与 core 的 FileContainer 常量必须完全一致。 */
#define LFC_MAGIC0 'L'
#define LFC_MAGIC1 'F'
#define LFC_MAGIC2 'C'
#define LFC_MAGIC3 '1'
#define LFC_HEADER_SIZE 9u          /* magic(4) + version(1) + seed(4) */
#define LFC_VERSION     1u
#define LFC_SEGMENT     0x4C464331u /* "LFC1" */

/* 判断缓冲区是否以 LFC1 魔数开头。 */
static int lfc_is_container(const uint8_t *data, size_t size) {
    if (size <= 4u) return 0;
    return data[0] == LFC_MAGIC0 && data[1] == LFC_MAGIC1
        && data[2] == LFC_MAGIC2 && data[3] == LFC_MAGIC3;
}

/**
 * 解开 LFC1 容器。
 *
 * @param data   完整文件内容
 * @param size   长度
 * @param outLen 输出:解密后长度
 * @return 新分配的明文缓冲区;失败返回 NULL(调用方 free)
 *
 * 失败时不给部分结果:宁愿让上层报"读不出来",也不要交出一段乱码去当
 * 源码解析 —— 后者会报出一堆毫不相干的语法错误。
 */
static uint8_t *lfc_open(const uint8_t *data, size_t size, size_t *outLen) {
    uint8_t master[32];
    uint8_t ks[64];
    uint8_t *out;
    uint32_t seed;
    size_t bodyLen;
    size_t i;
    int blockIdx = 0;

    if (!lfc_is_container(data, size)) return NULL;
    if (size < LFC_HEADER_SIZE) return NULL;
    if (data[4] != (uint8_t) LFC_VERSION) return NULL;

    seed = ((uint32_t) data[5] << 24) | ((uint32_t) data[6] << 16)
         | ((uint32_t) data[7] << 8) | (uint32_t) data[8];

    bodyLen = size - LFC_HEADER_SIZE;
    out = (uint8_t *) malloc(bodyLen > 0 ? bodyLen : 1u);
    if (!out) return NULL;

    lf_master_key(master);

    /*
    ** 与 PayloadCrypto.encrypt / PayloadDecryptor.decrypt 的公式**逐字对齐**:
    **   counter = (segment + blockIdx) ^ (seed * 0x9E3779B9)
    **   index   = i & 63            (块内偏移, 不是全局 i)
    **
    ** 两处都不能想当然:漏掉 "+ blockIdx" 会让每个 64 字节块共用同一段
    ** 密钥流(结构性弱点);用全局 i 当 index 会让第二块起全部错位。
    ** 这类错误的表现都是"解出来是乱码",而不是报错。
    */
    for (i = 0; i < bodyLen; i++) {
        if ((i & 63u) == 0u) {
            uint32_t counter = ((uint32_t) LFC_SEGMENT + (uint32_t) blockIdx)
                             ^ (seed * 0x9E3779B9u);
            lf_chacha20_block(master, counter, ks);
            blockIdx++;
        }
        out[i] = lf_unprotect_byte(data[LFC_HEADER_SIZE + i], i & 63u, ks);
    }
    {
        volatile uint8_t *p = master;
        int k;
        for (k = 0; k < 32; k++) p[k] = 0;
    }

    *outLen = bodyLen;
    return out;
}

#endif /* LF_CONTAINER_C */

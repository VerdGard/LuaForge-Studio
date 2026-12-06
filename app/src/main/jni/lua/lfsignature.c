/*
** lfsignature.c —— 运行时可变字节码签名的实现。
**
** 见 lua.h 里 LF_SIG_MAX 附近的说明:首字节 ESC 固定,ESC 之后的内容可变。
** 这里的实现刻意保持极简与无状态依赖 —— 它会被 ldump.c / lundump.c 在
** 每次 dump/undump 时调用,不该带来任何额外分配。
*/

#include <string.h>

#include "lprefix.h"
#include "lua.h"

/* LF_SIG_DEFAULT / LF_SIG_DEFAULT_LEN 定义在 lua.h —— 读写两端共用。 */

/* 空串表示"使用默认值"。这样未调用 lf_set_signature 时行为与旧版一致。 */
char lf_sig_body[LF_SIG_MAX + 1] = {0};

void lf_set_signature(const char *body) {
    if (body == NULL || body[0] == '\0') {
        /* 恢复默认 */
        lf_sig_body[0] = '\0';
        return;
    }
    /* 截断到上限,绝不让越界写 */
    size_t n = strlen(body);
    if (n > LF_SIG_MAX) {
        n = LF_SIG_MAX;
    }
    memcpy(lf_sig_body, body, n);
    lf_sig_body[n] = '\0';
}

int lf_sig_is_default(void) {
    return lf_sig_body[0] == '\0';
}

size_t lf_signature_body(const char **out) {
    if (lf_sig_body[0] == '\0') {
        *out = LF_SIG_DEFAULT;
        return LF_SIG_DEFAULT_LEN;
    }
    *out = lf_sig_body;
    return strlen(lf_sig_body);
}

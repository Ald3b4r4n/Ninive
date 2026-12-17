/* O Ghostscript redefine printf como macro, o que quebra __printflike do NDK. */
#include <sys/cdefs.h>
#undef __printflike
#define __printflike(x, y)

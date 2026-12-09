#include "stack.h"

#if TEAVM_THREADS
    _Thread_local TeaVM_StackFrame* teavm_stackTop = NULL;
#else
    TeaVM_StackFrame* teavm_stackTop = NULL;
#endif
package com.scoring.backend.security;

/** 运维请求上下文：OpsAuthInterceptor 在 preHandle 填充，afterCompletion 清理 */
public final class OpsContext {

    /** adminId 来自 token 的 aid claim，username 来自 sub，tokenVersion 来自 tv；拦截器已回查库确认 enabled 且 tv 一致 */
    public record Principal(Long adminId, String username, Integer tokenVersion) {
    }

    private static final ThreadLocal<Principal> HOLDER = new ThreadLocal<>();

    private OpsContext() {
    }

    public static void set(Principal principal) {
        HOLDER.set(principal);
    }

    public static Principal get() {
        return HOLDER.get();
    }

    public static void clear() {
        HOLDER.remove();
    }
}

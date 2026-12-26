package com.shortdrama.service;

/** 日志脱敏：不保存密码、授权头、签名查询串、支付密钥及完整邮箱。 */
public final class LogSanitizer {
    private LogSanitizer() {}
    public static String clean(String value,int limit) {
        String s=value==null?"":value;
        // 对 SQL/SDK 原因中可能出现的凭证字段与 URL 查询参数执行脱敏。
        s=s.replaceAll("(?i)Bearer\\s+[^\\s\"']+","Bearer [REDACTED]")
            .replaceAll("(?i)(password|passwd|secret(?:_access_key)?|access[_ -]?token|api[_ -]?secret|authorization|client[_ -]?secret|access[_ -]?key[_ -]?id)([\\s\"']*[:=][\\s\"']*)[^\\s,;\"'}]+","$1$2[REDACTED]")
            .replaceAll("https?://([^\\s?\"']+)\\?[^\\s\"']+","https://$1?[REDACTED]")
            .replaceAll("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}","[EMAIL]")
            .replaceAll("[A-Za-z0-9_+/=-]{40,}","[TOKEN]");
        return s.length()>limit?s.substring(0,limit)+"…":s;
    }
    /** 获取最深层原因，保留异常类型；遍历有界，避免恶意循环 cause 链。 */
    public static String reason(Throwable error) {
        if(error==null)return "";Throwable root=error;
        for(int i=0;i<20&&root.getCause()!=null&&root.getCause()!=root;i++)root=root.getCause();
        return clean(root.getClass().getSimpleName()+": "+root.getMessage(),1900);
    }
    /** 对需要写到服务器控制台的外部调用异常，保留代码位置与原因，先清理凭证再输出。 */
    public static Throwable safeThrowable(Throwable error){return safeThrowable(error,0);}
    private static Throwable safeThrowable(Throwable error,int depth){if(error==null||depth>=10)return null;RuntimeException safe=new RuntimeException(clean(error.getClass().getName()+": "+error.getMessage(),1900),error.getCause()==error?null:safeThrowable(error.getCause(),depth+1));safe.setStackTrace(error.getStackTrace());return safe;}
}

package com.shortdrama.config;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.spec.*;
import java.util.*;
import javax.crypto.Cipher;
import javax.crypto.spec.*;
import org.springframework.core.env.*;

/** R2 密钥信封：磁盘保留密文，解密值仅加入服务进程的内存配置。 */
public final class R2SecretEnvelope {
    private R2SecretEnvelope() { }
    public static Map<String,String> decrypt(Path envelopePath,Path keyPath)throws Exception{
        Map<String,String> config = openEnvelope(envelopePath,keyPath);
        for(String name:Arrays.asList("access_key","secret_key","bucket","endpoint","public_domain"))if(config.get(name)==null||config.get(name).trim().isEmpty())throw new IllegalArgumentException("加密 R2 配置字段不完整");
        if(!config.get("endpoint").matches("https://[a-f0-9]{32}\\.r2\\.cloudflarestorage\\.com")||!config.get("public_domain").startsWith("https://"))throw new IllegalArgumentException("加密 R2 配置端点无效");
        return config;
    }

    // Same server envelope, separate purpose-specific validation and consumers.
    static Map<String,String> openEnvelope(Path envelopePath,Path keyPath)throws Exception{
        ObjectMapper json=new ObjectMapper();Map<String,String> envelope=json.readValue(envelopePath.toFile(),new TypeReference<Map<String,String>>(){});
        String pem=new String(Files.readAllBytes(keyPath),StandardCharsets.US_ASCII);
        boolean pkcs1=pem.contains("BEGIN RSA PRIVATE KEY");
        byte[] encoded=Base64.getMimeDecoder().decode(pem.replaceAll("-----[^-]+-----","").replaceAll("\\s", ""));
        if(pkcs1){
            // 现有 OpenSSL RSA 私钥包装为 PKCS8，只在内存转换，不生成第二份私钥文件。
            byte[] version={2,1,0},algorithm={48,13,6,9,42,(byte)134,72,(byte)134,(byte)247,13,1,1,1,5,0};
            ByteArrayOutputStream sequence=new ByteArrayOutputStream();sequence.write(version);sequence.write(algorithm);sequence.write(der(4,encoded));encoded=der(48,sequence.toByteArray());
        }
        PrivateKey privateKey=KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(encoded));
        Cipher rsa=Cipher.getInstance("RSA/ECB/OAEPPadding");rsa.init(Cipher.DECRYPT_MODE,privateKey,new OAEPParameterSpec("SHA-256","MGF1",MGF1ParameterSpec.SHA256,PSource.PSpecified.DEFAULT));
        byte[] key=rsa.doFinal(Base64.getDecoder().decode(envelope.get("encryptedKey"))),plain=null;
        try{
            Cipher aes=Cipher.getInstance("AES/GCM/NoPadding");aes.init(Cipher.DECRYPT_MODE,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128,Base64.getDecoder().decode(envelope.get("iv"))));
            plain=aes.doFinal(Base64.getDecoder().decode(envelope.get("ciphertext")));
            return json.readValue(plain,new TypeReference<Map<String,String>>(){});
        }finally{Arrays.fill(key,(byte)0);Arrays.fill(encoded,(byte)0);if(plain!=null)Arrays.fill(plain,(byte)0);}
    }
    private static byte[] der(int tag,byte[] data)throws Exception{
        ByteArrayOutputStream out=new ByteArrayOutputStream();out.write(tag);
        if(data.length<128)out.write(data.length);else{int count=(32-Integer.numberOfLeadingZeros(data.length)+7)/8;out.write(128|count);for(int shift=(count-1)*8;shift>=0;shift-=8)out.write((data.length>>>shift)&255);}
        out.write(data);return out.toByteArray();
    }
    public static void enhance(ConfigurableEnvironment env){
        String path=env.getProperty("app.r2.sealed-config"),key=env.getProperty("app.r2.sealing-key");
        if((path==null||path.trim().isEmpty())&&(key==null||key.trim().isEmpty()))return;
        try{
            if(path==null||key==null||path.trim().isEmpty()||key.trim().isEmpty())throw new IllegalArgumentException();
            Map<String,String> config=decrypt(Paths.get(path),Paths.get(key));Map<String,Object> properties=new HashMap<>();
            properties.put("app.r2.access-key-id",config.get("access_key"));properties.put("app.r2.secret-access-key",config.get("secret_key"));
            properties.put("app.r2.bucket",config.get("bucket"));properties.put("app.r2.endpoint",config.get("endpoint"));properties.put("app.r2.public-domain",config.get("public_domain"));
            env.getPropertySources().addFirst(new MapPropertySource("encrypted-r2",properties));
        }catch(Exception error){
            // 不附带解密异常或配置内容，避免启动错误输出敏感数据；不退回旧凭证。
            throw new IllegalStateException("R2 加密配置读取失败，请检查密文、私钥和文件权限");
        }
    }
}

package com.shortdrama.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.*;
import java.util.*;
import java.util.zip.*;
import javax.crypto.*;
import javax.crypto.spec.*;

/** 日志归档压缩及 AES-GCM 加密；即使视频桶有公开 CDN，归档也不会暴露可读日志。 */
public class LogArchiveCodec {
    private final Path root;
    private final ObjectMapper json;
    public LogArchiveCodec(Path root,ObjectMapper json){this.root=root;this.json=json;}
    private synchronized byte[] key() throws IOException {
        Files.createDirectories(root);Path file=root.resolve(".archive-key");
        if(Files.isSymbolicLink(file))throw new IOException("归档密钥文件不能是符号链接");
        if(!Files.exists(file)){byte[] key=new byte[32];new SecureRandom().nextBytes(key);Files.write(file,key,StandardOpenOption.CREATE_NEW);}
        try{Files.setPosixFilePermissions(root,PosixFilePermissions.fromString("rwx------"));Files.setPosixFilePermissions(file,PosixFilePermissions.fromString("rw-------"));}catch(UnsupportedOperationException ignored){/* Windows 本地使用目录访问权限。 */}
        byte[] key=Files.readAllBytes(file);if(key.length!=32)throw new IOException("归档密钥长度无效");return key;
    }
    public Path encode(List<Map<String,Object>> rows) throws Exception {
        byte[] key=key(),iv=new byte[12];new SecureRandom().nextBytes(iv);Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128,iv));
        Path target=Files.createTempFile(root,"archive-",".nlog");
        try(OutputStream file=Files.newOutputStream(target)){file.write(new byte[]{'N','L','O','G','1'});file.write(iv);try(BufferedWriter writer=new BufferedWriter(new OutputStreamWriter(new GZIPOutputStream(new CipherOutputStream(file,cipher)),StandardCharsets.UTF_8))){for(Map<String,Object> row:rows){writer.write(json.writeValueAsString(row));writer.newLine();}}}
        catch(Exception e){Files.deleteIfExists(target);throw e;}return target;
    }
    /** 校验 SHA256 和 GCM 标签，完成整个解密后才返回分页内容。 */
    public List<Map<String,Object>> decode(Path file,String sha256) throws Exception {
        if(Files.size(file)>64*1024*1024||!sha256.equals(sha256(file)))throw new IOException("日志归档摘要或大小校验失败");
        List<Map<String,Object>> rows=new ArrayList<>();
        try(DataInputStream input=new DataInputStream(Files.newInputStream(file))){byte[] header=new byte[5],iv=new byte[12];input.readFully(header);input.readFully(iv);if(!Arrays.equals(header,new byte[]{'N','L','O','G','1'}))throw new IOException("归档格式无效");Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,new SecretKeySpec(key(),"AES"),new GCMParameterSpec(128,iv));
            try(BufferedReader reader=new BufferedReader(new InputStreamReader(new GZIPInputStream(new CipherInputStream(input,cipher)),StandardCharsets.UTF_8))){String line;int chars=0;while((line=reader.readLine())!=null){chars+=line.length();if(chars>20*1024*1024||rows.size()>=500)throw new IOException("归档内容超过安全读取限制");@SuppressWarnings("unchecked") Map<String,Object> row=json.readValue(line,Map.class);rows.add(row);}}
        }return rows;
    }
    public static String sha256(Path path) throws Exception {MessageDigest digest=MessageDigest.getInstance("SHA-256");try(InputStream in=Files.newInputStream(path)){byte[] block=new byte[8192];int n;while((n=in.read(block))>=0)digest.update(block,0,n);}StringBuilder out=new StringBuilder();for(byte b:digest.digest())out.append(String.format("%02x",b&255));return out.toString();}
}

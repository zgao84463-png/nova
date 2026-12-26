package com.shortdrama.service;

import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;
import java.nio.charset.StandardCharsets;

/** Database backups contain authenticated ciphertext; the encryption key stays on this server. */
public final class StripeCredentialVault {
    private final Path file;
    public StripeCredentialVault(Path file){this.file=file.toAbsolutePath().normalize();}
    private synchronized byte[] key() throws Exception {
        Path parent=file.getParent();Files.createDirectories(parent);
        if(Files.isSymbolicLink(file)||Files.isSymbolicLink(parent))throw new IllegalStateException("Invalid credential key path");
        if(!Files.exists(file)){
            byte[] value=new byte[32];new SecureRandom().nextBytes(value);
            try{Files.write(file,value,StandardOpenOption.CREATE_NEW);}catch(FileAlreadyExistsException ignored){}
        }
        try{Files.setPosixFilePermissions(parent,PosixFilePermissions.fromString("rwx------"));Files.setPosixFilePermissions(file,PosixFilePermissions.fromString("rw-------"));}catch(UnsupportedOperationException ignored){}
        byte[] value=Files.readAllBytes(file);if(value.length!=32)throw new IllegalStateException("Invalid credential encryption key");return value;
    }
    public String encrypt(String text,String context){
        try{byte[] iv=new byte[12];new SecureRandom().nextBytes(iv);Cipher c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,new SecretKeySpec(key(),"AES"),new GCMParameterSpec(128,iv));c.updateAAD(context.getBytes(StandardCharsets.UTF_8));byte[] body=c.doFinal(text.getBytes(StandardCharsets.UTF_8));byte[] out=new byte[iv.length+body.length];System.arraycopy(iv,0,out,0,iv.length);System.arraycopy(body,0,out,iv.length,body.length);return Base64.getEncoder().encodeToString(out);}catch(Exception e){throw new IllegalStateException("Could not protect Stripe credentials");}
    }
    public String decrypt(String text,String context){
        try{byte[] all=Base64.getDecoder().decode(text);if(all.length<28)throw new IllegalArgumentException();Cipher c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.DECRYPT_MODE,new SecretKeySpec(key(),"AES"),new GCMParameterSpec(128,Arrays.copyOfRange(all,0,12)));c.updateAAD(context.getBytes(StandardCharsets.UTF_8));return new String(c.doFinal(Arrays.copyOfRange(all,12,all.length)),StandardCharsets.UTF_8);}catch(Exception e){throw new IllegalStateException("Could not open Stripe credentials");}
    }
}

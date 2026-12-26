package com.shortdrama.config;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.spec.MGF1ParameterSpec;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.env.*;
import static org.junit.jupiter.api.Assertions.*;

/** 临时虚拟凭证验证密文完整性、OpenSSL 兼容性及失败关闭行为。 */
class R2SecretEnvelopeTest {
    @TempDir Path directory;
    private KeyPair pair; private Path sealed,key;
    private final ObjectMapper json=new ObjectMapper();
    @BeforeEach void prepare()throws Exception{
        KeyPairGenerator generator=KeyPairGenerator.getInstance("RSA");generator.initialize(2048);pair=generator.generateKeyPair();key=directory.resolve("key.pem");sealed=directory.resolve("r2.json");
        Files.write(key,("-----BEGIN PRIVATE KEY-----\n"+Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded())+"\n-----END PRIVATE KEY-----\n").getBytes(StandardCharsets.US_ASCII));
        Map<String,String> config=new HashMap<>();config.put("access_key","fixture-access");config.put("secret_key","fixture-secret");config.put("bucket","fixture");config.put("endpoint","https://0123456789abcdef0123456789abcdef.r2.cloudflarestorage.com");config.put("public_domain","https://fixture.example.com");
        byte[] aesKey=new byte[32],iv=new byte[12];new SecureRandom().nextBytes(aesKey);new SecureRandom().nextBytes(iv);
        Cipher aes=Cipher.getInstance("AES/GCM/NoPadding");aes.init(Cipher.ENCRYPT_MODE,new SecretKeySpec(aesKey,"AES"),new GCMParameterSpec(128,iv));
        Cipher rsa=Cipher.getInstance("RSA/ECB/OAEPPadding");rsa.init(Cipher.ENCRYPT_MODE,pair.getPublic(),new OAEPParameterSpec("SHA-256","MGF1",MGF1ParameterSpec.SHA256,PSource.PSpecified.DEFAULT));
        Map<String,String> envelope=new HashMap<>();envelope.put("encryptedKey",Base64.getEncoder().encodeToString(rsa.doFinal(aesKey)));envelope.put("iv",Base64.getEncoder().encodeToString(iv));envelope.put("ciphertext",Base64.getEncoder().encodeToString(aes.doFinal(json.writeValueAsBytes(config))));json.writeValue(sealed.toFile(),envelope);
    }
    private StandardEnvironment configured(){
        StandardEnvironment env=new StandardEnvironment();Map<String,Object> p=new HashMap<>();p.put("app.r2.sealed-config",sealed.toString());p.put("app.r2.sealing-key",key.toString());p.put("app.r2.access-key-id","previous");env.getPropertySources().addFirst(new MapPropertySource("fixture",p));return env;
    }
    @Test void validCiphertextLoadsOnlyMemoryProperties()throws Exception{
        StandardEnvironment env=configured();R2SecretEnvelope.enhance(env);assertEquals("fixture-access",env.getProperty("app.r2.access-key-id"));assertEquals("fixture-secret",env.getProperty("app.r2.secret-access-key"));
        assertFalse(new String(Files.readAllBytes(sealed),StandardCharsets.UTF_8).contains("fixture-secret"));try(java.util.stream.Stream<Path> files=Files.list(directory)){assertEquals(2,files.count());}
    }
    @Test void opensslPkcs1PrivateKeyConvertsOnlyInMemory()throws Exception{
        RSAPrivateCrtKey rsa=(RSAPrivateCrtKey)pair.getPrivate();ByteArrayOutputStream body=new ByteArrayOutputStream();
        for(java.math.BigInteger v:Arrays.asList(java.math.BigInteger.ZERO,rsa.getModulus(),rsa.getPublicExponent(),rsa.getPrivateExponent(),rsa.getPrimeP(),rsa.getPrimeQ(),rsa.getPrimeExponentP(),rsa.getPrimeExponentQ(),rsa.getCrtCoefficient()))body.write(der(2,v.toByteArray()));
        Files.write(key,("-----BEGIN RSA PRIVATE KEY-----\n"+Base64.getEncoder().encodeToString(der(48,body.toByteArray()))+"\n-----END RSA PRIVATE KEY-----\n").getBytes(StandardCharsets.US_ASCII));assertEquals("fixture-secret",R2SecretEnvelope.decrypt(sealed,key).get("secret_key"));
    }
    @Test void tamperingFailsWithoutSecretOrCause()throws Exception{
        Map<String,String> envelope=json.readValue(sealed.toFile(),new TypeReference<Map<String,String>>(){});byte[] bytes=Base64.getDecoder().decode(envelope.get("ciphertext"));bytes[0]^=1;envelope.put("ciphertext",Base64.getEncoder().encodeToString(bytes));json.writeValue(sealed.toFile(),envelope);
        IllegalStateException error=assertThrows(IllegalStateException.class,()->R2SecretEnvelope.enhance(configured()));assertNull(error.getCause());assertFalse(error.getMessage().contains("fixture-secret"));
    }
    @Test void missingKeySettingFailsClosed(){StandardEnvironment env=new StandardEnvironment();env.getPropertySources().addFirst(new MapPropertySource("fixture",Collections.singletonMap("app.r2.sealed-config",sealed.toString())));assertThrows(IllegalStateException.class,()->R2SecretEnvelope.enhance(env));}
    @Test void unsetEncryptionKeepsExistingConfiguration(){StandardEnvironment env=new StandardEnvironment();env.getPropertySources().addFirst(new MapPropertySource("fixture",Collections.singletonMap("app.r2.bucket","existing")));R2SecretEnvelope.enhance(env);assertEquals("existing",env.getProperty("app.r2.bucket"));}
    @Test void springBootLoadsRegisteredProcessorAfterYaml() {
        org.springframework.boot.SpringApplication app=new org.springframework.boot.SpringApplication(EmptyConfiguration.class);
        Map<String,Object> p=new HashMap<>();p.put("app.r2.sealed-config",sealed.toString());p.put("app.r2.sealing-key",key.toString());p.put("spring.config.location","optional:file:"+directory.toUri().getPath());
        app.setDefaultProperties(p);app.setWebApplicationType(org.springframework.boot.WebApplicationType.NONE);app.setLogStartupInfo(false);
        try(org.springframework.context.ConfigurableApplicationContext context=app.run()){assertEquals("fixture-access",context.getEnvironment().getProperty("app.r2.access-key-id"));}
    }
    @org.springframework.context.annotation.Configuration static class EmptyConfiguration { }
    private byte[] der(int tag,byte[] data)throws Exception{ByteArrayOutputStream out=new ByteArrayOutputStream();out.write(tag);if(data.length<128)out.write(data.length);else{int count=(32-Integer.numberOfLeadingZeros(data.length)+7)/8;out.write(128|count);for(int shift=(count-1)*8;shift>=0;shift-=8)out.write((data.length>>>shift)&255);}out.write(data);return out.toByteArray();}
}

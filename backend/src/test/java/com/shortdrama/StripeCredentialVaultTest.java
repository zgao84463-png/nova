package com.shortdrama;
import com.shortdrama.service.StripeCredentialVault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;
class StripeCredentialVaultTest {
    @TempDir Path directory;
    @Test void authenticatedEncryptionAndRestart(){StripeCredentialVault vault=new StripeCredentialVault(directory.resolve(".key"));String encrypted=vault.encrypt("secret-value","profile-one");assertFalse(encrypted.contains("secret-value"));assertEquals("secret-value",new StripeCredentialVault(directory.resolve(".key")).decrypt(encrypted,"profile-one"));assertThrows(IllegalStateException.class,()->vault.decrypt(encrypted,"profile-two"));}
    @Test void tamperingAndWrongServerKeyAreRejected(){StripeCredentialVault vault=new StripeCredentialVault(directory.resolve(".key"));String encrypted=vault.encrypt("secret-value","profile");byte[] damaged=java.util.Base64.getDecoder().decode(encrypted);damaged[damaged.length-1]^=1;assertThrows(IllegalStateException.class,()->vault.decrypt(java.util.Base64.getEncoder().encodeToString(damaged),"profile"));StripeCredentialVault other=new StripeCredentialVault(directory.resolve("other/.key"));assertThrows(IllegalStateException.class,()->other.decrypt(encrypted,"profile"));}
}

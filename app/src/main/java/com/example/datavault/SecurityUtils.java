package com.example.datavault;

import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public class SecurityUtils {

    // =========================================================================
    // DEVELOPER SECURITY KEYS (MANAGE & ROTATE THESE IN FUTURE UPDATES)
    // =========================================================================
    private static final String AES_BANK_SECRET_KEY = "DataVault_AES256_ProdKey_2026_v1";
    private static final String HMAC_OCS_VAULT_KEY  = "DataVault_OCS_Token_Secret_2026";
    private static final String ADMIN_MASTER_PIN    = "1150"; // PIN to unlock Admin changes

    // 1. AES-256 Encryption for User Bank Account / UPI ID
    public static String encryptBankAccount(String plainAccount) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            byte[] key = sha.digest(AES_BANK_SECRET_KEY.getBytes(StandardCharsets.UTF_8));
            SecretKeySpec secretKey = new SecretKeySpec(key, "AES");
            Cipher cipher = Cipher.getInstance("AES/ECB/PKCS5Padding");
            cipher.init(Cipher.ENCRYPT_MODE, secretKey);
            byte[] encrypted = cipher.doFinal(plainAccount.getBytes(StandardCharsets.UTF_8));
            return Base64.encodeToString(encrypted, Base64.NO_WRAP);
        } catch (Exception e) {
            return "ENC_ERR";
        }
    }

    // 2. HMAC-SHA256 Signature Generator for Stored Wholesale Data Tokens
    public static String generateVaultTokenHmac(String tokenId, String operatorTank, int volumeMb) {
        try {
            String payload = tokenId + ":" + operatorTank + ":" + volumeMb;
            Mac sha256Hmac = Mac.getInstance("HmacSHA256");
            SecretKeySpec secretKey = new SecretKeySpec(
                    HMAC_OCS_VAULT_KEY.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
            sha256Hmac.init(secretKey);
            byte[] hash = sha256Hmac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return Base64.encodeToString(hash, Base64.NO_WRAP).substring(0, 16);
        } catch (Exception e) {
            return "INVALID_HMAC";
        }
    }

    // 3. Verify Vault Token Integrity before crediting Buyer SIM
    public static boolean verifyVaultTokenHmac(String tokenId, String operatorTank, int volumeMb, String expectedHmac) {
        String calculated = generateVaultTokenHmac(tokenId, operatorTank, volumeMb);
        return calculated.equals(expectedHmac);
    }

    // 4. Anti-Double-Payout Idempotency Key
    public static String generateIdempotencyKey(String actionType, String mobile) {
        return actionType + "_" + mobile + "_" + UUID.randomUUID().toString().substring(0, 8);
    }

    // 5. Verify Developer Admin PIN before allowing price or capital changes
    public static boolean verifyAdminPin(String inputPin) {
        return ADMIN_MASTER_PIN.equals(inputPin);
    }
}
package com.example.datavault;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class DataExchangeDatabaseHelper extends SQLiteOpenHelper {

    private static final String DB_NAME = "DataVaultPremierApp.db";
    private static final int DB_VERSION = 5;

    public DataExchangeDatabaseHelper(Context context) {
        super(context, DB_NAME, null, DB_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        // TABLE 1: Dynamic System Pricing & Maintenance Config
        db.execSQL("CREATE TABLE app_system_config (" +
                "config_id INTEGER PRIMARY KEY, " +
                "sell_rate_per_gb_inr REAL, " +
                "buy_rate_per_gb_inr REAL, " +
                "maintenance_mode INTEGER)");

        // TABLE 2: Registered Users & Linked Bank Accounts
        db.execSQL("CREATE TABLE users_bank_accounts (" +
                "mobile_number TEXT PRIMARY KEY, " +
                "user_name TEXT, " +
                "sim_operator TEXT, " +
                "network_mode TEXT, " +
                "bank_name TEXT, " +
                "masked_account TEXT, " +
                "encrypted_account_aes TEXT, " +
                "bank_balance_inr REAL)");

        // TABLE 3: Telecom OCS Tower Quota Records
        db.execSQL("CREATE TABLE telecom_ocs_tower_records (" +
                "mobile_number TEXT PRIMARY KEY, " +
                "ocs_node_id TEXT, " +
                "plan_name TEXT, " +
                "daily_4g_limit_mb INTEGER, " +
                "used_4g_mb INTEGER, " +
                "remaining_4g_mb INTEGER, " +
                "upf_valve_state TEXT)");

        // TABLE 4: App Central Wholesale Data Vault (Survives 12:00 AM Reset)
        db.execSQL("CREATE TABLE app_data_vault_inventory (" +
                "vault_token_id TEXT PRIMARY KEY, " +
                "seller_mobile TEXT, " +
                "origin_operator_tank TEXT, " +
                "volume_mb INTEGER, " +
                "hmac_signature TEXT, " +
                "token_status TEXT, " +
                "buyer_mobile TEXT, " +
                "timestamp TEXT)");

        // TABLE 5: Passbook & Platform Financial Ledger
        db.execSQL("CREATE TABLE platform_financial_ledger (" +
                "txn_id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "idempotency_key TEXT UNIQUE, " +
                "user_mobile TEXT, " +
                "txn_title TEXT, " +
                "txn_subtitle TEXT, " +
                "user_delta_inr REAL, " +
                "app_reserve_after REAL, " +
                "app_profit_after REAL, " +
                "timestamp TEXT)");

        seedInitialSystem(db);
    }

    private void seedInitialSystem(SQLiteDatabase db) {
        ContentValues config = new ContentValues();
        config.put("config_id", 1);
        config.put("sell_rate_per_gb_inr", 6.00);
        config.put("buy_rate_per_gb_inr", 10.00);
        config.put("maintenance_mode", 0);
        db.insert("app_system_config", null, config);

        ContentValues initLedger = new ContentValues();
        initLedger.put("idempotency_key", "SEED_INIT_1000");
        initLedger.put("user_mobile", "APP_ADMIN");
        initLedger.put("txn_title", "Company Reserve Initialized");
        initLedger.put("txn_subtitle", "Float Account Ready for Instant IMPS");
        initLedger.put("user_delta_inr", 0.00);
        initLedger.put("app_reserve_after", 1000.00);
        initLedger.put("app_profit_after", 0.00);
        initLedger.put("timestamp", getTimeString());
        db.insert("platform_financial_ledger", null, initLedger);
    }

    // Complete Onboarding: Registers SIM + Links Bank Account + Sets Initial Plan State
    public void onboardUserAndLinkBank(String mobile, String name, String operator,
                                       String userType, String bankName, String rawAcc) {
        SQLiteDatabase db = this.getWritableDatabase();
        Cursor c = db.rawQuery("SELECT mobile_number FROM users_bank_accounts WHERE mobile_number=?",
                new String[]{mobile});
        boolean exists = c.moveToFirst();
        c.close();

        String last4 = rawAcc.length() >= 4 ? rawAcc.substring(rawAcc.length() - 4) : rawAcc;
        String masked = bankName + " A/C •••• " + last4;
        String encrypted = SecurityUtils.encryptBankAccount(rawAcc);

        if (exists) {
            ContentValues cv = new ContentValues();
            cv.put("user_name", name);
            cv.put("sim_operator", operator);
            cv.put("bank_name", bankName);
            cv.put("masked_account", masked);
            cv.put("encrypted_account_aes", encrypted);
            db.update("users_bank_accounts", cv, "mobile_number=?", new String[]{mobile});
        } else {
            boolean isSellerPlan = "SELLER".equalsIgnoreCase(userType);
            String netMode = isSellerPlan ? "TRUE 5G UNLIMITED + 2GB 4G" : "4G LTE (DAILY QUOTA EXHAUSTED)";
            String planName = isSellerPlan
                    ? "₹349 Unlimited 5G + 2.00 GB/Day 4G (₹6.23/GB)"
                    : "₹299 Plan • 0.00 GB Left Today (Needs Booster)";
            int limitMb = isSellerPlan ? 2048 : 1536;
            int usedMb  = isSellerPlan ? 512  : 1536; // Seller used 500MB, has 1.50GB left
            int remMb   = isSellerPlan ? 1536 : 0;    // Buyer has 0MB left

            ContentValues u = new ContentValues();
            u.put("mobile_number", mobile);
            u.put("user_name", name);
            u.put("sim_operator", operator);
            u.put("network_mode", netMode);
            u.put("bank_name", bankName);
            u.put("masked_account", masked);
            u.put("encrypted_account_aes", encrypted);
            u.put("bank_balance_inr", 500.00);
            db.insertWithOnConflict("users_bank_accounts", null, u, SQLiteDatabase.CONFLICT_REPLACE);

            ContentValues o = new ContentValues();
            o.put("mobile_number", mobile);
            o.put("ocs_node_id", operator + "_OCS_CORE_01");
            o.put("plan_name", planName);
            o.put("daily_4g_limit_mb", limitMb);
            o.put("used_4g_mb", usedMb);
            o.put("remaining_4g_mb", remMb);
            o.put("upf_valve_state", remMb > 0 ? "OPEN (" + remMb + " MB)" : "THROTTLED (0 MB)");
            db.insertWithOnConflict("telecom_ocs_tower_records", null, o, SQLiteDatabase.CONFLICT_REPLACE);
        }
    }

    public double[] getSystemPricingAndStatus() {
        SQLiteDatabase db = this.getReadableDatabase();
        Cursor c = db.rawQuery("SELECT sell_rate_per_gb_inr, buy_rate_per_gb_inr, maintenance_mode " +
                "FROM app_system_config WHERE config_id=1", null);
        double sellRate = 6.00, buyRate = 10.00, maint = 0;
        if (c.moveToFirst()) {
            sellRate = c.getDouble(0);
            buyRate = c.getDouble(1);
            maint = c.getInt(2);
        }
        c.close();
        return new double[]{sellRate, buyRate, maint};
    }

    public String updateAdminPricing(double newSellRatePerGb, double newBuyRatePerGb) {
        if (newSellRatePerGb <= 0 || newBuyRatePerGb <= newSellRatePerGb) {
            return "ERR:Buyer price must be greater than Seller payout.";
        }
        SQLiteDatabase db = this.getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put("sell_rate_per_gb_inr", newSellRatePerGb);
        cv.put("buy_rate_per_gb_inr", newBuyRatePerGb);
        db.update("app_system_config", cv, "config_id=1", null);
        return "OK:Live pricing updated!";
    }

    public String injectReserveCapital(double addAmountInr) {
        if (addAmountInr <= 0) return "ERR:Invalid amount";
        SQLiteDatabase db = this.getWritableDatabase();
        double[] fin = getLatestAppFinancials(db);
        double newReserve = fin[0] + addAmountInr;

        ContentValues ledger = new ContentValues();
        ledger.put("idempotency_key", SecurityUtils.generateIdempotencyKey("TOPUP", "ADMIN"));
        ledger.put("user_mobile", "APP_ADMIN");
        ledger.put("txn_title", "Founder Reserve Top-Up");
        ledger.put("txn_subtitle", "Added to Company Float Account");
        ledger.put("user_delta_inr", addAmountInr);
        ledger.put("app_reserve_after", newReserve);
        ledger.put("app_profit_after", fin[1]);
        ledger.put("timestamp", getTimeString());
        db.insert("platform_financial_ledger", null, ledger);
        return "OK:" + newReserve;
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        db.execSQL("DROP TABLE IF EXISTS app_system_config");
        db.execSQL("DROP TABLE IF EXISTS users_bank_accounts");
        db.execSQL("DROP TABLE IF EXISTS telecom_ocs_tower_records");
        db.execSQL("DROP TABLE IF EXISTS app_data_vault_inventory");
        db.execSQL("DROP TABLE IF EXISTS platform_financial_ledger");
        onCreate(db);
    }

    public String sellDataToApp(String mobile, int sellMb, String idempotencyKey) {
        double[] sys = getSystemPricingAndStatus();
        if (sys[2] == 1.0) return "ERR:Trading paused by Maintenance Mode.";
        double payoutInr = (sellMb / 1024.0) * sys[0];

        SQLiteDatabase db = this.getWritableDatabase();
        db.beginTransaction();
        try {
            double[] fin = getLatestAppFinancials(db);
            if (fin[0] < payoutInr) return "ERR:Company Reserve low! Top up in Founder Console.";

            Cursor c = db.rawQuery(
                    "SELECT o.remaining_4g_mb, u.sim_operator, u.masked_account " +
                            "FROM telecom_ocs_tower_records o JOIN users_bank_accounts u " +
                            "ON o.mobile_number = u.mobile_number WHERE o.mobile_number=?",
                    new String[]{mobile});
            if (!c.moveToFirst()) { c.close(); return "ERR:Account not found."; }
            int remMb = c.getInt(0);
            String operator = c.getString(1);
            String maskedBank = c.getString(2);
            c.close();

            if (remMb < sellMb) {
                return "ERR:You only have " + remMb + " MB left in your daily 4G quota.";
            }

            int newRemMb = remMb - sellMb;
            db.execSQL("UPDATE telecom_ocs_tower_records SET remaining_4g_mb=?, upf_valve_state=? WHERE mobile_number=?",
                    new Object[]{newRemMb, "OPEN (" + newRemMb + " MB)", mobile});

            String tokenId = "OCS_" + operator.substring(0, Math.min(3, operator.length())) + "_" +
                    (10000 + (int)(Math.random() * 89999));
            String tank = operator + "_TANK";
            String hmac = SecurityUtils.generateVaultTokenHmac(tokenId, tank, sellMb);

            ContentValues vault = new ContentValues();
            vault.put("vault_token_id", tokenId);
            vault.put("seller_mobile", mobile);
            vault.put("origin_operator_tank", tank);
            vault.put("volume_mb", sellMb);
            vault.put("hmac_signature", hmac);
            vault.put("token_status", "IN_STOCK");
            vault.put("buyer_mobile", "AVAILABLE");
            vault.put("timestamp", getTimeString());
            db.insertOrThrow("app_data_vault_inventory", null, vault);

            db.execSQL("UPDATE users_bank_accounts SET bank_balance_inr = bank_balance_inr + ? WHERE mobile_number=?",
                    new Object[]{payoutInr, mobile});

            double newReserve = fin[0] - payoutInr;
            ContentValues ledger = new ContentValues();
            ledger.put("idempotency_key", idempotencyKey);
            ledger.put("user_mobile", mobile);
            ledger.put("txn_title", "Sold " + String.format(Locale.US, "%.2f GB", sellMb / 1024.0) + " Unused 4G Data");
            ledger.put("txn_subtitle", "IMPS Auto-Credit to " + maskedBank + " • Ref: " + tokenId);
            ledger.put("user_delta_inr", payoutInr);
            ledger.put("app_reserve_after", newReserve);
            ledger.put("app_profit_after", fin[1]);
            ledger.put("timestamp", getTimeString());
            db.insertOrThrow("platform_financial_ledger", null, ledger);

            db.setTransactionSuccessful();
            return "OK|" + tokenId + "|" + maskedBank + "|" + newRemMb + "|" + String.format(Locale.US, "%.2f", payoutInr);
        } catch (Exception e) {
            return "ERR:" + e.getMessage();
        } finally {
            db.endTransaction();
        }
    }

    public String buyDataFromApp(String buyerMobile, int buyMb, String targetOp, String idempotencyKey) {
        double[] sys = getSystemPricingAndStatus();
        if (sys[2] == 1.0) return "ERR:Recharges paused by Maintenance Mode.";
        double priceInr = (buyMb / 1024.0) * sys[1];
        double sellerCostEquivalent = (buyMb / 1024.0) * sys[0];

        SQLiteDatabase db = this.getWritableDatabase();
        db.beginTransaction();
        try {
            int totalVaultMb = getTotalInStockVaultMb();
            if (totalVaultMb < buyMb) {
                return "ERR:DataVault Pool currently has " + totalVaultMb + " MB in stock! Log in with a Seller account first and sell unused 4G data.";
            }

            Cursor c = db.rawQuery(
                    "SELECT u.bank_balance_inr, u.masked_account, o.remaining_4g_mb " +
                            "FROM users_bank_accounts u JOIN telecom_ocs_tower_records o " +
                            "ON u.mobile_number = o.mobile_number WHERE u.mobile_number=?",
                    new String[]{buyerMobile});
            if (!c.moveToFirst()) { c.close(); return "ERR:Buyer profile not found."; }
            double bankBal = c.getDouble(0);
            String maskedBank = c.getString(1);
            int currentMb = c.getInt(2);
            c.close();

            if (bankBal < priceInr) return "ERR:Insufficient Linked Bank Balance.";

            int neededMb = buyMb;
            String usedTokenId = "POOL_SWAP";
            String originTank = "JIO_TANK";

            Cursor vc = db.rawQuery("SELECT vault_token_id, origin_operator_tank, volume_mb, hmac_signature " +
                    "FROM app_data_vault_inventory WHERE token_status='IN_STOCK' ORDER BY rowid ASC", null);
            while (vc.moveToNext() && neededMb > 0) {
                String tId = vc.getString(0);
                String oTank = vc.getString(1);
                int vMb = vc.getInt(2);
                String hmac = vc.getString(3);

                if (!SecurityUtils.verifyVaultTokenHmac(tId, oTank, vMb, hmac)) {
                    vc.close();
                    return "ERR:HMAC Security Verification Failed!";
                }
                usedTokenId = tId;
                originTank = oTank;

                if (vMb <= neededMb) {
                    neededMb -= vMb;
                    db.execSQL("UPDATE app_data_vault_inventory SET token_status='SOLD_TO_BUYER', buyer_mobile=? WHERE vault_token_id=?",
                            new Object[]{buyerMobile, tId});
                } else {
                    int leftoverMb = vMb - neededMb;
                    String newHmac = SecurityUtils.generateVaultTokenHmac(tId, oTank, leftoverMb);
                    db.execSQL("UPDATE app_data_vault_inventory SET volume_mb=?, hmac_signature=? WHERE vault_token_id=?",
                            new Object[]{leftoverMb, newHmac, tId});
                    neededMb = 0;
                }
            }
            vc.close();

            db.execSQL("UPDATE users_bank_accounts SET bank_balance_inr = bank_balance_inr - ?, network_mode='4G HIGH-SPEED ACTIVE' WHERE mobile_number=?",
                    new Object[]{priceInr, buyerMobile});

            int newBuyerMb = currentMb + buyMb;
            db.execSQL("UPDATE telecom_ocs_tower_records SET remaining_4g_mb=?, upf_valve_state=? WHERE mobile_number=?",
                    new Object[]{newBuyerMb, "OPEN (" + newBuyerMb + " MB)", buyerMobile});

            double netMargin = priceInr - sellerCostEquivalent;
            double[] fin = getLatestAppFinancials(db);
            double newReserve = fin[0] + priceInr;
            double newProfit = fin[1] + netMargin;

            ContentValues ledger = new ContentValues();
            ledger.put("idempotency_key", idempotencyKey);
            ledger.put("user_mobile", buyerMobile);
            ledger.put("txn_title", "Recharged " + String.format(Locale.US, "%.2f GB", buyMb / 1024.0) + " (" + targetOp + ")");
            ledger.put("txn_subtitle", "UPI Paid via " + maskedBank + " • Swapped from " + originTank);
            ledger.put("user_delta_inr", -priceInr);
            ledger.put("app_reserve_after", newReserve);
            ledger.put("app_profit_after", newProfit);
            ledger.put("timestamp", getTimeString());
            db.insertOrThrow("platform_financial_ledger", null, ledger);

            db.setTransactionSuccessful();
            return "OK|" + usedTokenId + "|" + originTank + "|" + targetOp + "|" + newBuyerMb + "|" + String.format(Locale.US, "%.2f", priceInr);
        } catch (Exception e) {
            return "ERR:" + e.getMessage();
        } finally {
            db.endTransaction();
        }
    }

    public String simulateMidnightReset() {
        SQLiteDatabase db = this.getWritableDatabase();
        db.execSQL("UPDATE telecom_ocs_tower_records SET used_4g_mb = 0, remaining_4g_mb = daily_4g_limit_mb, " +
                "upf_valve_state = 'OPEN (Fresh Midnight Quota)'");
        int savedMb = getTotalInStockVaultMb();
        return "12:00 AM Midnight Reset Complete! All personal SIM cards wiped their leftover daily data & reset to a fresh 2.00 GB, while " +
                String.format(Locale.US, "%.2f GB", savedMb / 1024.0) + " stored inside DataVault survived untouched!";
    }

    public int getTotalInStockVaultMb() {
        SQLiteDatabase db = this.getReadableDatabase();
        Cursor c = db.rawQuery("SELECT SUM(volume_mb) FROM app_data_vault_inventory WHERE token_status='IN_STOCK'", null);
        int total = 0;
        if (c.moveToFirst()) total = c.getInt(0);
        c.close();
        return total;
    }

    public double[] getLatestAppFinancials(SQLiteDatabase db) {
        Cursor c = db.rawQuery("SELECT app_reserve_after, app_profit_after FROM platform_financial_ledger " +
                "ORDER BY txn_id DESC LIMIT 1", null);
        double reserve = 1000.00, profit = 0.00;
        if (c.moveToFirst()) {
            reserve = c.getDouble(0);
            profit = c.getDouble(1);
        }
        c.close();
        return new double[]{reserve, profit};
    }

    public void resetFullDemo() {
        SQLiteDatabase db = this.getWritableDatabase();
        onUpgrade(db, 4, 5);
    }

    private String getTimeString() {
        return new SimpleDateFormat("hh:mm a", Locale.US).format(new Date());
    }
}
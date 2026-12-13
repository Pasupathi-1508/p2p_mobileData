package com.example.datavault;

import android.annotation.SuppressLint;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import android.telephony.TelephonyManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import androidx.appcompat.app.AppCompatActivity;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {

    private WebView superAppWebView;
    private DataExchangeDatabaseHelper dbHelper;
    private String currentMobile = "";

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        dbHelper = new DataExchangeDatabaseHelper(this);
        superAppWebView = findViewById(R.id.superAppWebView);

        WebSettings ws = superAppWebView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        superAppWebView.setWebChromeClient(new WebChromeClient());
        superAppWebView.setWebViewClient(new WebViewClient());
        superAppWebView.addJavascriptInterface(new NativePremierBridge(), "AndroidBridge");

        superAppWebView.loadDataWithBaseURL(
                "https://datavault.in/",
                buildPremierRechargeAppHtml(),
                "text/html",
                "UTF-8",
                null
        );
    }

    public class NativePremierBridge {

        @JavascriptInterface
        public String completeLoginAndBankLink(String name, String mobile, String operator,
                                               String roleType, String bankName, String accNo) {
            dbHelper.onboardUserAndLinkBank(mobile, name, operator, roleType, bankName, accNo);
            currentMobile = mobile;
            return "OK";
        }

        @JavascriptInterface
        public void switchExistingAccount(String mobile) {
            currentMobile = mobile;
        }

        @JavascriptInterface
        public String getAppStateJson() {
            try {
                SQLiteDatabase db = dbHelper.getReadableDatabase();
                JSONObject root = new JSONObject();

                TelephonyManager tm = (TelephonyManager) getSystemService(Context.TELEPHONY_SERVICE);
                String hwSim = (tm != null && tm.getSimOperatorName() != null && !tm.getSimOperatorName().isEmpty())
                        ? tm.getSimOperatorName().toUpperCase(Locale.ROOT) : "JIO / AIRTEL";
                root.put("hardwareSim", hwSim);

                double[] sys = dbHelper.getSystemPricingAndStatus();
                double[] fin = dbHelper.getLatestAppFinancials(db);
                int poolMb = dbHelper.getTotalInStockVaultMb();
                root.put("sellRate", sys[0]);
                root.put("buyRate", sys[1]);
                root.put("appReserve", fin[0]);
                root.put("appProfit", fin[1]);
                root.put("poolMb", poolMb);

                // List of already-onboarded accounts in this session for quick switching after login
                JSONArray savedUsers = new JSONArray();
                Cursor uc = db.rawQuery("SELECT u.mobile_number, u.user_name, u.sim_operator, u.masked_account, o.remaining_4g_mb " +
                        "FROM users_bank_accounts u JOIN telecom_ocs_tower_records o ON u.mobile_number=o.mobile_number", null);
                while (uc.moveToNext()) {
                    JSONObject uo = new JSONObject();
                    uo.put("mobile", uc.getString(0));
                    uo.put("name", uc.getString(1));
                    uo.put("op", uc.getString(2));
                    uo.put("bank", uc.getString(3));
                    uo.put("remMb", uc.getInt(4));
                    savedUsers.put(uo);
                }
                uc.close();
                root.put("savedUsers", savedUsers);

                if (!currentMobile.isEmpty()) {
                    Cursor c = db.rawQuery(
                            "SELECT u.mobile_number, u.user_name, u.sim_operator, u.network_mode, " +
                                    "u.bank_name, u.masked_account, u.bank_balance_inr, " +
                                    "o.plan_name, o.daily_4g_limit_mb, o.used_4g_mb, o.remaining_4g_mb, o.upf_valve_state " +
                                    "FROM users_bank_accounts u JOIN telecom_ocs_tower_records o " +
                                    "ON u.mobile_number = o.mobile_number WHERE u.mobile_number=?",
                            new String[]{currentMobile});
                    if (c.moveToFirst()) {
                        root.put("mobile", c.getString(0));
                        root.put("name", c.getString(1));
                        root.put("operator", c.getString(2));
                        root.put("netMode", c.getString(3));
                        root.put("bankName", c.getString(4));
                        root.put("maskedBank", c.getString(5));
                        root.put("bankBal", c.getDouble(6));
                        root.put("planName", c.getString(7));
                        root.put("limitMb", c.getInt(8));
                        root.put("usedMb", c.getInt(9));
                        root.put("remMb", c.getInt(10));
                        root.put("valve", c.getString(11));
                    }
                    c.close();

                    JSONArray passbookArr = new JSONArray();
                    Cursor pc = db.rawQuery("SELECT txn_title, txn_subtitle, user_delta_inr, timestamp " +
                                    "FROM platform_financial_ledger WHERE user_mobile=? ORDER BY txn_id DESC LIMIT 15",
                            new String[]{currentMobile});
                    while (pc.moveToNext()) {
                        JSONObject item = new JSONObject();
                        item.put("title", pc.getString(0));
                        item.put("sub", pc.getString(1));
                        item.put("delta", pc.getDouble(2));
                        item.put("time", pc.getString(3));
                        passbookArr.put(item);
                    }
                    pc.close();
                    root.put("passbook", passbookArr);
                }

                JSONArray vaultArr = new JSONArray();
                Cursor vc = db.rawQuery("SELECT vault_token_id, origin_operator_tank, volume_mb, token_status " +
                        "FROM app_data_vault_inventory ORDER BY rowid DESC LIMIT 10", null);
                while (vc.moveToNext()) {
                    JSONObject v = new JSONObject();
                    v.put("id", vc.getString(0));
                    v.put("tank", vc.getString(1));
                    v.put("mb", vc.getInt(2));
                    v.put("status", vc.getString(3));
                    vaultArr.put(v);
                }
                vc.close();
                root.put("vaultTokens", vaultArr);

                return root.toString();
            } catch (Exception e) {
                return "{}";
            }
        }

        @JavascriptInterface
        public String sellDataNow(int sellMb) {
            String idem = SecurityUtils.generateIdempotencyKey("SELL", currentMobile);
            return dbHelper.sellDataToApp(currentMobile, sellMb, idem);
        }

        @JavascriptInterface
        public String buyDataNow(int buyMb, String targetOperator) {
            String idem = SecurityUtils.generateIdempotencyKey("BUY", currentMobile);
            return dbHelper.buyDataFromApp(currentMobile, buyMb, targetOperator, idem);
        }

        @JavascriptInterface
        public boolean verifyFounderPin(String pin) {
            return SecurityUtils.verifyAdminPin(pin);
        }

        @JavascriptInterface
        public String adminUpdateRates(double sellRate, double buyRate) {
            return dbHelper.updateAdminPricing(sellRate, buyRate);
        }

        @JavascriptInterface
        public String adminInjectCapital(double amt) {
            return dbHelper.injectReserveCapital(amt);
        }

        @JavascriptInterface
        public String adminMidnightReset() {
            return dbHelper.simulateMidnightReset();
        }

        @JavascriptInterface
        public void adminFactoryReset() {
            dbHelper.resetFullDemo();
            currentMobile = "";
        }
    }

    private String buildPremierRechargeAppHtml() {
        return "<!DOCTYPE html><html><head><meta charset='utf-8'>" +
                "<meta name='viewport' content='width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no'>" +
                "<style>" +
                "*{box-sizing:border-box;margin:0;padding:0;-webkit-tap-highlight-color:transparent;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;}" +
                "body{background:#F2F5FA;color:#0F172A;min-height:100vh;overflow-x:hidden;}" +
                /* Premier Royal Indigo Header (PhonePe / MyJio Style) */
                ".royal-hero{background:linear-gradient(145deg,#2E1065 0%,#4338CA 55%,#1D4ED8 100%);color:#FFF;padding:22px 20px 32px;border-radius:0 0 32px 32px;box-shadow:0 12px 30px rgba(46,16,101,0.28);}" +
                ".brand-bar{display:flex;justify-content:space-between;align-items:center;}" +
                ".brand-logo{display:flex;align-items:center;gap:10px;font-size:19px;font-weight:900;letter-spacing:-0.4px;}" +
                ".logo-badge{width:38px;height:38px;border-radius:12px;background:#FFF;color:#4338CA;display:flex;align-items:center;justify-content:center;font-weight:900;font-size:18px;box-shadow:0 4px 12px rgba(0,0,0,0.2);}" +
                ".founder-lock-btn{background:rgba(255,255,255,0.14);border:1px solid rgba(255,255,255,0.25);color:#FFF;padding:7px 13px;border-radius:99px;font-size:12px;font-weight:700;cursor:pointer;}" +
                /* White Premier Surface Cards */
                ".surface-card{background:#FFFFFF;border-radius:24px;padding:22px;margin:16px 18px;box-shadow:0 10px 28px rgba(15,23,42,0.06);border:1px solid #E2E8F0;}" +
                ".overlap-card{margin-top:-22px;}" +
                ".step-pill{display:inline-block;background:#EEF2FF;color:#4338CA;font-weight:800;font-size:11px;padding:5px 12px;border-radius:99px;letter-spacing:0.5px;margin-bottom:10px;}" +
                ".card-h1{font-size:22px;font-weight:900;color:#0F172A;letter-spacing:-0.5px;}" +
                ".card-sub{font-size:13px;color:#64748B;margin-top:4px;line-height:1.4;}" +
                ".field-lbl{font-size:12px;font-weight:800;color:#334155;margin-top:16px;margin-bottom:6px;display:block;text-transform:uppercase;letter-spacing:0.5px;}" +
                ".text-in{width:100%;background:#F8FAFC;border:1.5px solid #CBD5E1;border-radius:16px;padding:15px 16px;font-size:16px;font-weight:700;color:#0F172A;outline:none;transition:0.2s;}" +
                ".text-in:focus{border-color:#4338CA;background:#FFF;box-shadow:0 0 0 3px rgba(67,56,202,0.12);}" +
                /* Carrier Brand Grid */
                ".carrier-grid{display:grid;grid-template-columns:repeat(4,1fr);gap:10px;margin-top:6px;}" +
                ".carrier-box{border:2px solid #E2E8F0;background:#F8FAFC;border-radius:16px;padding:12px 6px;text-align:center;cursor:pointer;transition:0.2s;}" +
                ".carrier-box.selected{border-color:#4338CA;background:#EEF2FF;box-shadow:0 6px 16px rgba(67,56,202,0.15);}" +
                ".c-circle{width:38px;height:38px;border-radius:50%;margin:0 auto 6px;display:flex;align-items:center;justify-content:center;color:#FFF;font-weight:900;font-size:12px;}" +
                ".c-name{font-size:12px;font-weight:800;color:#1E293B;}" +
                /* Role / Plan Status Selector */
                ".role-grid{display:grid;grid-template-columns:1fr 1fr;gap:12px;margin-top:8px;}" +
                ".role-card{border:2px solid #E2E8F0;background:#F8FAFC;border-radius:18px;padding:14px;cursor:pointer;text-align:left;}" +
                ".role-card.selected{border-color:#4338CA;background:#EEF2FF;}" +
                /* Primary Royal CTA Button */
                ".primary-btn{width:100%;background:linear-gradient(135deg,#4338CA 0%,#2563EB 100%);color:#FFF;border:none;border-radius:18px;padding:17px;font-size:16px;font-weight:900;margin-top:20px;box-shadow:0 10px 24px rgba(37,99,235,0.32);cursor:pointer;}" +
                ".primary-btn:active{transform:scale(0.99);}" +
                ".emerald-btn{background:linear-gradient(135deg,#059669 0%,#10B981 100%);box-shadow:0 10px 24px rgba(16,185,129,0.32);}" +
                /* Bank Selection Grid */
                ".bank-grid{display:grid;grid-template-columns:repeat(3,1fr);gap:10px;margin-top:8px;}" +
                ".bank-tile{border:2px solid #E2E8F0;background:#F8FAFC;border-radius:16px;padding:12px 8px;text-align:center;font-size:12px;font-weight:800;color:#1E293B;cursor:pointer;}" +
                ".bank-tile.selected{border-color:#059669;background:#ECFDF5;color:#065F46;}" +
                /* Main Consumer App Layout */
                ".app-wrap{padding-bottom:94px;}" +
                ".user-top-row{display:flex;justify-content:space-between;align-items:center;margin-top:18px;}" +
                ".wallet-badge{background:rgba(255,255,255,0.16);border:1px solid rgba(255,255,255,0.3);padding:10px 16px;border-radius:18px;text-align:right;backdrop-filter:blur(8px);}" +
                /* Unique Split-Meter Data Exchange Widget */
                ".split-meter{display:grid;grid-template-columns:1fr 1fr;gap:12px;margin-top:16px;}" +
                ".pipe-box{border-radius:18px;padding:16px;position:relative;overflow:hidden;}" +
                ".pipe-5g{background:linear-gradient(135deg,#EEF2FF,#E0E7FF);border:1.5px solid #818CF8;}" +
                ".pipe-4g{background:linear-gradient(135deg,#ECFDF5,#D1FAE5);border:1.5px solid #34D399;}" +
                ".quota-bar-bg{width:100%;height:14px;background:#E2E8F0;border-radius:99px;overflow:hidden;margin:14px 0 8px;display:flex;}" +
                ".quota-fill-remain{background:linear-gradient(90deg,#2563EB,#06B6D4);height:100%;transition:0.3s;}" +
                ".quota-fill-sell{background:linear-gradient(90deg,#10B981,#34D399);height:100%;transition:0.3s;}" +
                ".pack-selector{display:grid;grid-template-columns:repeat(3,1fr);gap:12px;margin-top:14px;}" +
                ".sell-pill{border:2px solid #E2E8F0;background:#F8FAFC;border-radius:18px;padding:14px 8px;text-align:center;cursor:pointer;}" +
                ".sell-pill.active{border-color:#059669;background:#ECFDF5;box-shadow:0 6px 16px rgba(5,150,105,0.15);}" +
                /* Traditional Premier Recharge Plan Cards */
                ".plan-ticket{background:#FFFFFF;border-radius:22px;padding:20px;margin:0 18px 14px;box-shadow:0 8px 22px rgba(15,23,42,0.05);border:1.5px solid #E2E8F0;display:flex;justify-content:space-between;align-items:center;position:relative;}" +
                ".plan-badge{display:inline-block;background:#DCFCE7;color:#15803D;font-size:11px;font-weight:900;padding:4px 10px;border-radius:8px;margin-bottom:8px;}" +
                ".price-buy-btn{background:linear-gradient(135deg,#4338CA,#2563EB);color:#FFF;border:none;border-radius:16px;padding:14px 22px;font-size:18px;font-weight:900;box-shadow:0 6px 16px rgba(67,56,202,0.3);cursor:pointer;}" +
                /* Bottom Navigation Bar */
                ".bottom-nav{position:fixed;bottom:0;left:0;right:0;height:74px;background:#FFFFFF;border-top:1px solid #E2E8F0;display:grid;grid-template-columns:repeat(3,1fr);z-index:100;box-shadow:0 -8px 24px rgba(15,23,42,0.06);}" +
                ".b-tab{display:flex;flex-direction:column;align-items:center;justify-content:center;color:#64748B;font-size:12px;font-weight:800;cursor:pointer;}" +
                ".b-tab.active{color:#4338CA;}" +
                ".b-ico{font-size:22px;margin-bottom:3px;}" +
                /* Top SMS OTP Toast & Modals */
                ".otp-toast{position:fixed;top:16px;left:18px;right:18px;background:#0F172A;color:#FFF;padding:16px 18px;border-radius:18px;z-index:300;box-shadow:0 16px 36px rgba(0,0,0,0.35);display:none;align-items:center;justify-content:space-between;border-left:5px solid #10B981;}" +
                ".modal-mask{position:fixed;inset:0;background:rgba(15,23,42,0.65);backdrop-filter:blur(6px);z-index:250;display:none;align-items:flex-end;justify-content:center;}" +
                ".modal-box{background:#FFFFFF;width:100%;border-radius:30px 30px 0 0;padding:26px 22px 34px;}" +
                ".upi-grid{display:grid;grid-template-columns:repeat(3,1fr);gap:10px;margin-top:16px;}" +
                ".upi-key{background:#F1F5F9;border:1px solid #CBD5E1;border-radius:16px;height:56px;font-size:22px;font-weight:900;color:#0F172A;display:flex;align-items:center;justify-content:center;cursor:pointer;}" +
                "</style></head><body>" +

                /* SIMULATED SMS OTP BANNER */
                "<div class='otp-toast' id='otpBanner'>" +
                "  <div><div style='font-size:11px;color:#34D399;font-weight:800;'>💬 TELECOM SMS VERIFICATION</div>" +
                "  <div style='font-size:14px;font-weight:800;margin-top:3px;'>Your DataVault SIM OTP is <span style='color:#FACC15;font-size:17px;' id='otpCodeTxt'>4829</span></div></div>" +
                "  <button onclick='autoFillOtp()' style='background:#10B981;color:#FFF;border:none;padding:8px 12px;border-radius:10px;font-weight:800;font-size:12px;'>Auto-Fill</button>" +
                "</div>" +

                /* ================================================================== */
                /* SCREEN A: MANDATORY STEP 1 (MOBILE LOGIN & SIM OTP VERIFICATION)   */
                /* ================================================================== */
                "<div id='screenLoginStep1' style='display:block;'>" +
                "  <div class='royal-hero'>" +
                "    <div class='brand-bar'>" +
                "      <div class='brand-logo'><div class='logo-badge'>DV</div><span>DataVault Pay</span></div>" +
                "      <button class='founder-lock-btn' onclick='openFounderAuthModal()'>🔒 Founder Login</button>" +
                "    </div>" +
                "    <div style='margin-top:22px;'>" +
                "      <div style='font-size:26px;font-weight:900;line-height:1.2;'>India's Smart Mobile Data Exchange &amp; Recharge App</div>" +
                "      <div style='font-size:13px;color:#E0E7FF;margin-top:6px;'>Sell unused daily 4G data before 12:00 AM • Buy data at 50% off</div>" +
                "    </div>" +
                "  </div>" +

                "  <div class='surface-card overlap-card'>" +
                "    <span class='step-pill'>STEP 1 OF 2 • SIM LOGIN &amp; VERIFICATION</span>" +
                "    <div class='card-h1'>Login with Mobile Number</div>" +
                "    <div class='card-sub'>Verify your SIM operator to sync your live cell tower quota</div>" +

                "    <label class='field-lbl'>Your Full Name</label>" +
                "    <input class='text-in' id='loginName' placeholder='Enter your name (e.g., Pasupathi)'/>" +

                "    <label class='field-lbl'>10-Digit Mobile Number</label>" +
                "    <input class='text-in' id='loginMobile' type='tel' maxlength='10' placeholder='Enter 10-digit mobile number'/>" +

                "    <label class='field-lbl'>Select Your SIM Operator</label>" +
                "    <div class='carrier-grid'>" +
                "      <div class='carrier-box selected' id='simJIO' onclick=\"pickSim('JIO')\"><div class='c-circle' style='background:#0284C7;'>Jio</div><div class='c-name'>Jio 5G</div></div>" +
                "      <div class='carrier-box' id='simAIRTEL' onclick=\"pickSim('AIRTEL')\"><div class='c-circle' style='background:#E11D48;'>Airtel</div><div class='c-name'>Airtel</div></div>" +
                "      <div class='carrier-box' id='simVI' onclick=\"pickSim('VI')\"><div class='c-circle' style='background:#D97706;'>Vi</div><div class='c-name'>Vi India</div></div>" +
                "      <div class='carrier-box' id='simBSNL' onclick=\"pickSim('BSNL')\"><div class='c-circle' style='background:#059669;'>BSNL</div><div class='c-name'>BSNL</div></div>" +
                "    </div>" +

                "    <label class='field-lbl'>Select Your Account Type / Current SIM Status</label>" +
                "    <div class='role-grid'>" +
                "      <div class='role-card selected' id='roleSELLER' onclick=\"pickRole('SELLER')\">" +
                "        <div style='font-size:13px;font-weight:900;color:#4338CA;'>📶 5G Seller SIM</div>" +
                "        <div style='font-size:11px;color:#64748B;margin-top:3px;'>Has 1.50 GB unused 4G data to sell before 12 AM</div>" +
                "      </div>" +
                "      <div class='role-card' id='roleBUYER' onclick=\"pickRole('BUYER')\">" +
                "        <div style='font-size:13px;font-weight:900;color:#E11D48;'>⚡ 4G Buyer SIM</div>" +
                "        <div style='font-size:11px;color:#64748B;margin-top:3px;'>0.00 GB left today • Needs ₹10 data recharge</div>" +
                "      </div>" +
                "    </div>" +

                "    <div id='otpInputSection' style='display:none;margin-top:16px;padding-top:14px;border-top:1px dashed #CBD5E1;'>" +
                "      <label class='field-lbl' style='margin-top:0;color:#059669;'>Enter 4-Digit SMS OTP Sent to Your SIM</label>" +
                "      <input class='text-in' id='loginOtpInput' type='tel' maxlength='4' placeholder='• • • •' style='text-align:center;letter-spacing:10px;font-size:22px;'/>" +
                "    </div>" +

                "    <button class='primary-btn' id='btnStep1Action' onclick='handleStep1Button()'>Send OTP to Verify SIM →</button>" +
                "  </div>" +

                /* SAVED SESSION ACCOUNTS (Appears after you link at least 1 account so you can switch between Buyer & Seller) */
                "  <div class='surface-card' id='savedAccountsCard' style='display:none;'>" +
                "    <div style='font-size:12px;font-weight:900;color:#64748B;text-transform:uppercase;'>Previously Linked Accounts on This Device</div>" +
                "    <div id='savedAccountsList' style='margin-top:10px;'></div>" +
                "  </div>" +
                "</div>" +

                /* ================================================================== */
                /* SCREEN B: MANDATORY STEP 2 (LINK BANK ACCOUNT FOR INSTANT PAYOUTS) */
                /* ================================================================== */
                "<div id='screenLoginStep2' style='display:none;'>" +
                "  <div class='royal-hero'>" +
                "    <div class='brand-bar'>" +
                "      <div class='brand-logo'><div class='logo-badge'>🏦</div><span>Link Bank Account</span></div>" +
                "      <span style='font-size:12px;background:rgba(255,255,255,0.2);padding:5px 12px;border-radius:99px;font-weight:800;'>AES-256 SECURE</span>" +
                "    </div>" +
                "    <div style='margin-top:18px;'>" +
                "      <div style='font-size:22px;font-weight:900;'>Where Should We Send Your Money?</div>" +
                "      <div style='font-size:13px;color:#E0E7FF;margin-top:4px;'>When you sell 1 GB, ₹6 is deposited directly into this bank account. When you buy 1 GB, ₹10 is debited via UPI.</div>" +
                "    </div>" +
                "  </div>" +

                "  <div class='surface-card overlap-card'>" +
                "    <span class='step-pill' style='background:#ECFDF5;color:#059669;'>STEP 2 OF 2 • MANDATORY BANK LINKING</span>" +
                "    <div class='card-h1'>Select Your Primary Bank</div>" +
                "    <div class='card-sub' id='step2SimSummary'>Verified SIM: +91 9876543210 (JIO)</div>" +

                "    <div class='bank-grid' style='margin-top:14px;'>" +
                "      <div class='bank-tile selected' id='bnkSBI' onclick=\"pickBank('SBI Bank','SBIN0004421')\">🏛 SBI Bank</div>" +
                "      <div class='bank-tile' id='bnkHDFC' onclick=\"pickBank('HDFC Bank','HDFC0001288')\">🏦 HDFC Bank</div>" +
                "      <div class='bank-tile' id='bnkICICI' onclick=\"pickBank('ICICI Bank','ICIC0000912')\">🏦 ICICI Bank</div>" +
                "      <div class='bank-tile' id='bnkINDIAN' onclick=\"pickBank('Indian Bank','IDIB000C045')\">🏛 Indian Bank</div>" +
                "      <div class='bank-tile' id='bnkAXIS' onclick=\"pickBank('Axis Bank','UTIB0000410')\">🏦 Axis Bank</div>" +
                "      <div class='bank-tile' id='bnkCANARA' onclick=\"pickBank('Canara Bank','CNRB0001822')\">🏛 Canara Bank</div>" +
                "    </div>" +

                "    <label class='field-lbl'>Bank Account Number or UPI ID</label>" +
                "    <input class='text-in' id='bankAccInput' placeholder='Enter Account No (e.g. 4421009988) or UPI ID'/>" +

                "    <label class='field-lbl'>Bank IFSC Code</label>" +
                "    <input class='text-in' id='bankIfscInput' value='SBIN0004421'/>" +

                "    <button class='primary-btn emerald-btn' onclick='completeBankLinkAndEnterApp()'>✓ Link Bank Account &amp; Enter App</button>" +
                "  </div>" +
                "</div>" +

                /* ================================================================== */
                /* SCREEN C: MAIN PREMIER RECHARGE & DATA EXCHANGE SUPER-APP          */
                /* ================================================================== */
                "<div id='screenMainApp' class='app-wrap' style='display:none;'>" +
                "  <div class='royal-hero'>" +
                "    <div class='brand-bar'>" +
                "      <div class='brand-logo'>" +
                "        <div class='logo-badge' id='topUserInitial'>P</div>" +
                "        <div>" +
                "          <div style='font-size:16px;font-weight:900;' id='topUserName'>User</div>" +
                "          <div style='font-size:11px;color:#CBD5E1;font-weight:600;' id='topUserSimSub'>+91 9876543210 • JIO</div>" +
                "        </div>" +
                "      </div>" +
                "      <button class='founder-lock-btn' onclick='logoutToLoginScreen()'>⇄ Switch / Logout</button>" +
                "    </div>" +

                "    <div class='user-top-row'>" +
                "      <div>" +
                "        <div style='font-size:11px;color:#C7D2FE;font-weight:800;text-transform:uppercase;'>Linked Bank Account</div>" +
                "        <div style='font-size:14px;font-weight:800;margin-top:2px;' id='topMaskedBank'>SBI Bank A/C •••• 9988</div>" +
                "      </div>" +
                "      <div class='wallet-badge'>" +
                "        <div style='font-size:10px;color:#A7F3D0;font-weight:800;'>BANK BALANCE</div>" +
                "        <div style='font-size:20px;font-weight:900;color:#FFF;' id='topBankBalance'>₹500.00</div>" +
                "      </div>" +
                "    </div>" +
                "  </div>" +

                /* ------------------------------------------------------------------ */
                /* CONSUMER TAB 1: UNIQUE 5G/4G SPLIT-METER & INSTANT SELL STUDIO     */
                /* ------------------------------------------------------------------ */
                "  <div id='consumerTab1' style='display:block;'>" +
                "    <div class='surface-card overlap-card'>" +
                "      <div style='display:flex;justify-content:space-between;align-items:center;'>" +
                "        <span class='step-pill' style='margin:0;' id='homePlanBadge'>LIVE SIM QUOTA ANALYZER</span>" +
                "        <span style='font-size:12px;font-weight:900;color:#DC2626;' id='homeMidnightClock'>⏳ Resets at 12:00 AM</span>" +
                "      </div>" +

                /* UNIQUE UX: DUAL 5G UNLIMITED VS 4G EXPIRING SPLIT-METER */
                "      <div class='split-meter'>" +
                "        <div class='pipe-box pipe-5g'>" +
                "          <div style='font-size:11px;font-weight:900;color:#4338CA;'>5G UNLIMITED PIPE</div>" +
                "          <div style='font-size:22px;font-weight:900;color:#1E1B4B;margin-top:4px;'>∞ ACTIVE</div>" +
                "          <div style='font-size:11px;color:#475569;margin-top:4px;'>0 MB deducted from your 4G pack while on 5G</div>" +
                "        </div>" +
                "        <div class='pipe-box pipe-4g'>" +
                "          <div style='font-size:11px;font-weight:900;color:#047857;'>4G DAILY BUCKET</div>" +
                "          <div style='font-size:22px;font-weight:900;color:#064E3B;margin-top:4px;' id='homeRemGbBig'>1.50 GB</div>" +
                "          <div style='font-size:11px;color:#065F46;margin-top:4px;' id='homeRemMbSub'>1,536 MB Wasting at 12 AM</div>" +
                "        </div>" +
                "      </div>" +

                "      <div class='quota-bar-bg'>" +
                "        <div class='quota-fill-remain' id='barRemainWidth' style='width:50%;'></div>" +
                "        <div class='quota-fill-sell' id='barSellWidth' style='width:25%;'></div>" +
                "      </div>" +
                "      <div style='display:flex;justify-content:space-between;font-size:12px;font-weight:700;color:#475569;'>" +
                "        <span id='homeUsedTxt'>Used on 4G Today: 512 MB</span>" +
                "        <span id='homeTotalTxt'>Daily Limit: 2,048 MB (2 GB)</span>" +
                "      </div>" +
                "    </div>" +

                /* SELL UNUSED DATA FOR INSTANT BANK CASH CARD */
                "    <div class='surface-card'>" +
                "      <div style='display:flex;justify-content:space-between;align-items:center;'>" +
                "        <div>" +
                "          <div class='card-h1' style='font-size:19px;'>Sell Unused 4G Data Now</div>" +
                "          <div class='card-sub'>Instant IMPS transfer straight to your linked bank</div>" +
                "        </div>" +
                "        <div style='background:#ECFDF5;border:1.5px solid #10B981;padding:8px 14px;border-radius:16px;text-align:right;'>" +
                "          <div style='font-size:10px;font-weight:800;color:#047857;'>YOU GET</div>" +
                "          <div style='font-size:22px;font-weight:900;color:#059669;' id='sellPayoutBadge'>+₹6.00</div>" +
                "        </div>" +
                "      </div>" +

                "      <div class='pack-selector'>" +
                "        <div class='sell-pill' id='sPill512' onclick='selectSellAmount(512)'>" +
                "          <div style='font-size:16px;font-weight:900;color:#0F172A;'>0.50 GB</div>" +
                "          <div style='font-size:12px;font-weight:800;color:#059669;margin-top:2px;' id='sTxt512'>Get ₹3.00</div>" +
                "        </div>" +
                "        <div class='sell-pill active' id='sPill1024' onclick='selectSellAmount(1024)'>" +
                "          <div style='font-size:16px;font-weight:900;color:#0F172A;'>1.00 GB</div>" +
                "          <div style='font-size:12px;font-weight:800;color:#059669;margin-top:2px;' id='sTxt1024'>Get ₹6.00</div>" +
                "        </div>" +
                "        <div class='sell-pill' id='sPill1536' onclick='selectSellAmount(1536)'>" +
                "          <div style='font-size:16px;font-weight:900;color:#0F172A;'>1.50 GB</div>" +
                "          <div style='font-size:12px;font-weight:800;color:#059669;margin-top:2px;' id='sTxt1536'>Get ₹9.00</div>" +
                "        </div>" +
                "      </div>" +

                "      <button class='primary-btn emerald-btn' id='btnSellMainCta' onclick='executeSellNow()'>Sell 1.00 GB &amp; Credit ₹6.00 to Bank →</button>" +
                "    </div>" +
                "  </div>" +

                /* ------------------------------------------------------------------ */
                /* CONSUMER TAB 2: PREMIER RECHARGE STORE (LIKE PHONEPE / MYJIO)      */
                /* ------------------------------------------------------------------ */
                "  <div id='consumerTab2' style='display:none;'>" +
                "    <div class='surface-card overlap-card'>" +
                "      <span class='step-pill'>INSTANT 4G/5G DATA BOOSTER RECHARGE</span>" +
                "      <div style='display:flex;justify-content:space-between;align-items:center;background:#F8FAFC;border:1.5px solid #CBD5E1;padding:14px 16px;border-radius:18px;margin-top:6px;'>" +
                "        <div>" +
                "          <div style='font-size:11px;font-weight:800;color:#64748B;'>RECHARGING MOBILE NUMBER</div>" +
                "          <div style='font-size:20px;font-weight:900;color:#0F172A;margin-top:2px;' id='storeTargetMobile'>+91 9123456789</div>" +
                "        </div>" +
                "        <span style='background:#4338CA;color:#FFF;padding:6px 12px;border-radius:10px;font-size:12px;font-weight:800;' id='storeTargetOp'>AIRTEL</span>" +
                "      </div>" +
                "      <div style='margin-top:12px;display:flex;justify-content:space-between;align-items:center;font-size:13px;background:#ECFDF5;padding:10px 14px;border-radius:12px;'>" +
                "        <span style='color:#065F46;font-weight:700;'>🟢 Community Data Pool Stock:</span>" +
                "        <span style='color:#047857;font-weight:900;' id='storePoolStockTxt'>0.00 GB Available</span>" +
                "      </div>" +
                "    </div>" +

                "    <div class='plan-ticket'>" +
                "      <div style='max-width:65%;'>" +
                "        <span class='plan-badge'>🔥 BESTSELLER • SAVE 55%</span>" +
                "        <div style='font-size:22px;font-weight:900;color:#0F172A;'>1.00 GB Data Pack</div>" +
                "        <div style='font-size:12px;color:#64748B;margin-top:4px;'>Jio/Airtel Official Price: <s style='color:#DC2626;font-weight:700;'>₹19 - ₹22</s></div>" +
                "        <div style='font-size:11px;color:#4338CA;font-weight:700;margin-top:4px;'>✓ Instant Tower Credit • Valid till Midnight</div>" +
                "      </div>" +
                "      <button class='price-buy-btn' id='btnStoreBuy1024' onclick='openUpiPinPad(1024)'>₹10</button>" +
                "    </div>" +

                "    <div class='plan-ticket'>" +
                "      <div style='max-width:65%;'>" +
                "        <span class='plan-badge' style='background:#E0F2FE;color:#0369A1;'>⚡ MINI EMERGENCY PACK</span>" +
                "        <div style='font-size:20px;font-weight:900;color:#0F172A;'>0.50 GB (512 MB)</div>" +
                "        <div style='font-size:12px;color:#64748B;margin-top:4px;'>Ideal for quick browsing, Maps &amp; UPI</div>" +
                "      </div>" +
                "      <button class='price-buy-btn' id='btnStoreBuy512' onclick='openUpiPinPad(512)'>₹5</button>" +
                "    </div>" +

                "    <div class='plan-ticket'>" +
                "      <div style='max-width:65%;'>" +
                "        <span class='plan-badge' style='background:#FEF3C7;color:#B45309;'>🎬 HEAVY STREAMING PACK</span>" +
                "        <div style='font-size:20px;font-weight:900;color:#0F172A;'>1.50 GB Turbo Pack</div>" +
                "        <div style='font-size:12px;color:#64748B;margin-top:4px;'>Jio/Airtel Official Price: <s style='color:#DC2626;font-weight:700;'>₹29+</s></div>" +
                "      </div>" +
                "      <button class='price-buy-btn' id='btnStoreBuy1536' onclick='openUpiPinPad(1536)'>₹15</button>" +
                "    </div>" +
                "  </div>" +

                /* ------------------------------------------------------------------ */
                /* CONSUMER TAB 3: LINKED BANK PASSBOOK & STATEMENT                   */
                /* ------------------------------------------------------------------ */
                "  <div id='consumerTab3' style='display:none;'>" +
                "    <div class='surface-card overlap-card' style='background:linear-gradient(135deg,#064E3B,#047857);color:#FFF;border:none;'>" +
                "      <div style='display:flex;justify-content:space-between;'>" +
                "        <span style='font-size:11px;font-weight:800;color:#A7F3D0;letter-spacing:1px;'>PRIMARY LINKED BANK ACCOUNT</span>" +
                "        <span style='font-size:10px;background:rgba(255,255,255,0.2);padding:3px 8px;border-radius:6px;font-weight:800;'>NPCI VERIFIED</span>" +
                "      </div>" +
                "      <div style='font-size:36px;font-weight:900;margin-top:12px;' id='passbookBalBig'>₹500.00</div>" +
                "      <div style='font-size:14px;font-weight:800;color:#D1FAE5;margin-top:6px;' id='passbookBankName'>SBI BANK A/C •••• 4421</div>" +
                "    </div>" +

                "    <div class='surface-card'>" +
                "      <div class='card-h1' style='font-size:17px;margin-bottom:12px;'>Live Bank &amp; Data Passbook</div>" +
                "      <div id='passbookEntriesContainer'></div>" +
                "    </div>" +
                "  </div>" +

                /* 3-TAB CONSUMER BOTTOM BAR */
                "  <div class='bottom-nav'>" +
                "    <div class='b-tab active' id='bNav1' onclick='switchConsumerTab(1)'><div class='b-ico'>⚡</div><span>My Data &amp; Sell</span></div>" +
                "    <div class='b-tab' id='bNav2' onclick='switchConsumerTab(2)'><div class='b-ico'>📲</div><span>Recharge Store</span></div>" +
                "    <div class='b-tab' id='bNav3' onclick='switchConsumerTab(3)'><div class='b-ico'>🏦</div><span>Bank Passbook</span></div>" +
                "  </div>" +
                "</div>" +

                /* ================================================================== */
                /* SCREEN D: FOUNDER ADMIN PORTAL (PASSWORD NEVER SHOWN ON SCREEN)    */
                /* ================================================================== */
                "<div id='screenFounderPortal' style='display:none;padding-bottom:40px;'>" +
                "  <div class='royal-hero' style='background:linear-gradient(145deg,#0F172A,#1E293B);'>" +
                "    <div class='brand-bar'>" +
                "      <div class='brand-logo'><div class='logo-badge' style='background:#FACC15;color:#0F172A;'>⚙</div><span>Founder Command Center</span></div>" +
                "      <button class='founder-lock-btn' onclick='exitFounderPortal()'>Exit Admin ✕</button>" +
                "    </div>" +
                "    <div style='margin-top:18px;display:grid;grid-template-columns:1fr 1fr;gap:12px;'>" +
                "      <div style='background:rgba(255,255,255,0.08);padding:14px;border-radius:16px;'>" +
                "        <div style='font-size:10px;color:#94A3B8;font-weight:800;'>COMPANY RESERVE BANK</div>" +
                "        <div style='font-size:24px;font-weight:900;color:#FFF;margin-top:4px;' id='admReserve'>₹1,000.00</div>" +
                "      </div>" +
                "      <div style='background:rgba(16,185,129,0.15);padding:14px;border-radius:16px;border:1px solid rgba(16,185,129,0.3);'>" +
                "        <div style='font-size:10px;color:#A7F3D0;font-weight:800;'>NET PLATFORM PROFIT</div>" +
                "        <div style='font-size:24px;font-weight:900;color:#34D399;margin-top:4px;' id='admProfit'>+₹0.00</div>" +
                "      </div>" +
                "    </div>" +
                "  </div>" +

                "  <div class='surface-card overlap-card'>" +
                "    <div class='card-h1' style='font-size:18px;'>Dynamic Pricing &amp; Reserve Capital</div>" +
                "    <div style='display:grid;grid-template-columns:1fr 1fr;gap:10px;margin-top:12px;'>" +
                "      <div><label class='field-lbl' style='margin-top:0;'>Seller Payout (₹/GB)</label><input class='text-in' id='admSellIn' type='number' value='6'/></div>" +
                "      <div><label class='field-lbl' style='margin-top:0;'>Buyer Price (₹/GB)</label><input class='text-in' id='admBuyIn' type='number' value='10'/></div>" +
                "    </div>" +
                "    <button class='primary-btn' style='margin-top:12px;padding:14px;' onclick='saveFounderPricing()'>Update Live App Pricing</button>" +
                "    <div style='display:flex;gap:10px;margin-top:14px;'>" +
                "      <input class='text-in' id='admCapIn' type='number' placeholder='Add Reserve Capital (₹)'/>" +
                "      <button class='price-buy-btn' style='background:#059669;' onclick='addFounderCapital()'>+ Inject ₹</button>" +
                "    </div>" +
                "  </div>" +

                "  <div class='surface-card'>" +
                "    <div class='card-h1' style='font-size:18px;'>12:00 AM Telecom OCS Simulator</div>" +
                "    <div class='card-sub'>Proves that bought 4G data inside our Wholesale Vault survives the 12:00 AM midnight reset</div>" +
                "    <button class='primary-btn' style='background:#D97706;margin-top:14px;padding:14px;' onclick='triggerMidnightReset()'>🌙 Simulate 12:00 AM Midnight Reset</button>" +
                "    <button class='primary-btn' style='background:#475569;margin-top:10px;padding:14px;' onclick='triggerFactoryReset()'>🔄 Factory Reset All Demo Data</button>" +
                "    <div id='admVaultList' style='margin-top:14px;background:#0F172A;color:#4ADE80;padding:14px;border-radius:14px;font-family:monospace;font-size:11px;'></div>" +
                "  </div>" +
                "</div>" +

                /* ================================================================== */
                /* MODAL 1: DISCREET FOUNDER PASSWORD MODAL (NO PASSWORD HINT SHOWN!) */
                /* ================================================================== */
                "<div class='modal-mask' id='modalFounderAuth' style='align-items:center;padding:20px;'>" +
                "  <div class='surface-card' style='width:100%;margin:0;'>" +
                "    <div class='card-h1'>🔒 Founder Authorization</div>" +
                "    <div class='card-sub'>Enter your private Founder Security Passcode to access treasury &amp; pricing controls.</div>" +
                "    <input class='text-in' id='founderPinInput' type='password' placeholder='Enter Passcode' style='margin-top:14px;text-align:center;font-size:20px;letter-spacing:6px;'/>" +
                "    <button class='primary-btn' onclick='verifyFounderLogin()'>Unlock Command Center</button>" +
                "    <button onclick=\"closeModal('modalFounderAuth')\" style='width:100%;background:none;border:none;color:#64748B;font-weight:800;margin-top:12px;padding:10px;'>Cancel</button>" +
                "  </div>" +
                "</div>" +

                /* ================================================================== */
                /* MODAL 2: OFFICIAL NPCI UPI 4-DIGIT PIN KEYPAD                      */
                /* ================================================================== */
                "<div class='modal-mask' id='modalUpiPin'>" +
                "  <div class='modal-box'>" +
                "    <div style='display:flex;justify-content:space-between;align-items:center;border-bottom:1px solid #E2E8F0;padding-bottom:12px;'>" +
                "      <div><div style='font-size:15px;font-weight:900;color:#0F172A;' id='upiBankHeader'>SBI BANK</div><div style='font-size:12px;color:#64748B;' id='upiSubHeader'>DataVault Recharge</div></div>" +
                "      <div style='font-size:22px;font-weight:900;color:#4338CA;' id='upiAmountHeader'>₹10.00</div>" +
                "    </div>" +
                "    <div style='text-align:center;margin-top:18px;font-size:12px;font-weight:800;color:#475569;'>ENTER 4-DIGIT UPI PIN</div>" +
                "    <div id='upiPinDots' style='text-align:center;font-size:32px;letter-spacing:14px;margin:10px 0;color:#0F172A;font-weight:900;'>○ ○ ○ ○</div>" +
                "    <div class='upi-grid'>" +
                "      <div class='upi-key' onclick=\"tapUpiKey('1')\">1</div><div class='upi-key' onclick=\"tapUpiKey('2')\">2</div><div class='upi-key' onclick=\"tapUpiKey('3')\">3</div>" +
                "      <div class='upi-key' onclick=\"tapUpiKey('4')\">4</div><div class='upi-key' onclick=\"tapUpiKey('5')\">5</div><div class='upi-key' onclick=\"tapUpiKey('6')\">6</div>" +
                "      <div class='upi-key' onclick=\"tapUpiKey('7')\">7</div><div class='upi-key' onclick=\"tapUpiKey('8')\">8</div><div class='upi-key' onclick=\"tapUpiKey('9')\">9</div>" +
                "      <div class='upi-key' onclick=\"tapUpiKey('B')\">⌫</div><div class='upi-key' onclick=\"tapUpiKey('0')\">0</div><div class='upi-key' style='background:#059669;color:#FFF;' onclick=\"tapUpiKey('OK')\">✓</div>" +
                "    </div>" +
                "    <button onclick=\"closeModal('modalUpiPin')\" style='width:100%;background:none;border:none;color:#64748B;font-weight:800;margin-top:14px;padding:8px;'>Cancel Transaction</button>" +
                "  </div>" +
                "</div>" +

                /* ================================================================== */
                /* MODAL 3: VERIFIED BANK / RECHARGE RECEIPT                          */
                /* ================================================================== */
                "<div class='modal-mask' id='modalReceipt' style='align-items:center;padding:20px;'>" +
                "  <div class='surface-card' style='width:100%;margin:0;text-align:center;padding:28px 22px;'>" +
                "    <div id='rcptCircle' style='width:68px;height:68px;border-radius:50%;background:#059669;color:#FFF;font-size:34px;font-weight:900;display:flex;align-items:center;justify-content:center;margin:0 auto 14px;'>✓</div>" +
                "    <div id='rcptBigVal' style='font-size:34px;font-weight:900;color:#059669;'>+₹6.00</div>" +
                "    <div id='rcptHeading' style='font-size:19px;font-weight:900;color:#0F172A;margin-top:4px;'>Bank Payout Successful</div>" +
                "    <div id='rcptBody' style='font-size:13px;color:#475569;margin-top:14px;background:#F8FAFC;padding:14px;border-radius:16px;line-height:1.6;border:1px solid #E2E8F0;'></div>" +
                "    <button class='primary-btn' style='margin-top:18px;padding:15px;' onclick=\"closeModal('modalReceipt')\">Done</button>" +
                "  </div>" +
                "</div>" +

                "<script>" +
                "let state = {};" +
                "let onboardingSim = 'JIO';" +
                "let onboardingRole = 'SELLER';" +
                "let onboardingBank = 'SBI Bank';" +
                "let otpSent = false;" +
                "let generatedOtp = '4829';" +
                "let selectedSellMb = 1024;" +
                "let pendingBuyMb = 1024;" +
                "let upiPinStr = '';" +

                "function refreshState() {" +
                "  state = JSON.parse(AndroidBridge.getAppStateJson());" +
                "  renderSavedAccountsList();" +
                "  if(!state.mobile) return;" +

                "  document.getElementById('topUserInitial').innerText = state.name.charAt(0).toUpperCase();" +
                "  document.getElementById('topUserName').innerText = state.name;" +
                "  document.getElementById('topUserSimSub').innerText = '+91 ' + state.mobile + ' • ' + state.operator + ' SIM';" +
                "  document.getElementById('topMaskedBank').innerText = state.maskedBank;" +
                "  document.getElementById('topBankBalance').innerText = '₹' + state.bankBal.toFixed(2);" +

                "  document.getElementById('homePlanBadge').innerText = state.operator + ' • ' + state.netMode;" +
                "  document.getElementById('homeRemGbBig').innerText = (state.remMb/1024).toFixed(2) + ' GB';" +
                "  document.getElementById('homeRemMbSub').innerText = state.remMb + ' MB Leftover 4G';" +
                "  document.getElementById('homeUsedTxt').innerText = 'Used Today: ' + state.usedMb + ' MB';" +
                "  document.getElementById('homeTotalTxt').innerText = 'Daily 4G Quota: ' + state.limitMb + ' MB';" +

                "  updateSellUI();" +

                "  document.getElementById('storeTargetMobile').innerText = '+91 ' + state.mobile;" +
                "  document.getElementById('storeTargetOp').innerText = state.operator;" +
                "  document.getElementById('storePoolStockTxt').innerText = (state.poolMb/1024).toFixed(2) + ' GB (' + state.poolMb + ' MB) Available';" +
                "  document.getElementById('btnStoreBuy1024').innerText = '₹' + (state.buyRate*1.0).toFixed(0);" +
                "  document.getElementById('btnStoreBuy512').innerText = '₹' + (state.buyRate*0.5).toFixed(0);" +
                "  document.getElementById('btnStoreBuy1536').innerText = '₹' + (state.buyRate*1.5).toFixed(0);" +

                "  document.getElementById('passbookBalBig').innerText = '₹' + state.bankBal.toFixed(2);" +
                "  document.getElementById('passbookBankName').innerText = state.maskedBank.toUpperCase();" +

                "  let pb = '';" +
                "  if(!state.passbook || state.passbook.length===0) {" +
                "    pb = '<div style=\"color:#64748B;font-size:13px;padding:12px 0;\">No transactions yet. Sell unused data or recharge a pack!</div>';" +
                "  } else {" +
                "    state.passbook.forEach(t => {" +
                "      const cr = t.delta >= 0;" +
                "      pb += `<div style='display:flex;justify-content:space-between;align-items:center;padding:12px 0;border-bottom:1px solid #F1F5F9;'><div><div style='font-weight:800;font-size:14px;color:#0F172A;'>${t.title}</div><div style='font-size:11px;color:#64748B;margin-top:2px;'>${t.time} • ${t.sub}</div></div><div style='font-weight:900;font-size:15px;color:${cr?'#059669':'#DC2626'};'>${cr?'+':'-'}₹${Math.abs(t.delta).toFixed(2)}</div></div>`;" +
                "    });" +
                "  }" +
                "  document.getElementById('passbookEntriesContainer').innerHTML = pb;" +

                "  document.getElementById('admReserve').innerText = '₹' + state.appReserve.toFixed(2);" +
                "  document.getElementById('admProfit').innerText = '+₹' + state.appProfit.toFixed(2);" +
                "  let vt = 'WHOLESALE VAULT TOKENS (30-DAY VALIDITY):<br><br>';" +
                "  if(!state.vaultTokens || state.vaultTokens.length===0) vt += 'No tokens in vault yet.';" +
                "  else state.vaultTokens.forEach(v => { vt += `• ${v.id} | ${v.tank} | ${v.mb}MB | ${v.status}<br>`; });" +
                "  document.getElementById('admVaultList').innerHTML = vt;" +
                "}" +

                "function renderSavedAccountsList() {" +
                "  if(!state.savedUsers || state.savedUsers.length === 0) {" +
                "    document.getElementById('savedAccountsCard').style.display = 'none';" +
                "    return;" +
                "  }" +
                "  document.getElementById('savedAccountsCard').style.display = 'block';" +
                "  let html = '';" +
                "  state.savedUsers.forEach(u => {" +
                "    html += `<div onclick=\"quickLoginSaved('${u.mobile}')\" style='display:flex;justify-content:space-between;align-items:center;padding:12px;background:#F8FAFC;border:1.5px solid #CBD5E1;border-radius:14px;margin-top:8px;cursor:pointer;'><div><div style='font-weight:900;font-size:14px;'>${u.name} (${u.op})</div><div style='font-size:11px;color:#64748B;'>+91 ${u.mobile} • ${u.bank} • ${(u.remMb/1024).toFixed(2)} GB Left</div></div><span style='color:#4338CA;font-weight:900;font-size:13px;'>Login →</span></div>`;" +
                "  });" +
                "  document.getElementById('savedAccountsList').innerHTML = html;" +
                "}" +

                "function quickLoginSaved(mob) {" +
                "  AndroidBridge.switchExistingAccount(mob);" +
                "  document.getElementById('screenLoginStep1').style.display = 'none';" +
                "  document.getElementById('screenLoginStep2').style.display = 'none';" +
                "  document.getElementById('screenMainApp').style.display = 'block';" +
                "  refreshState();" +
                "}" +

                "function pickSim(op) {" +
                "  onboardingSim = op;" +
                "  ['JIO','AIRTEL','VI','BSNL'].forEach(k => document.getElementById('sim'+k).className = 'carrier-box' + (k===op?' selected':''));" +
                "}" +

                "function pickRole(r) {" +
                "  onboardingRole = r;" +
                "  document.getElementById('roleSELLER').className = 'role-card' + (r==='SELLER'?' selected':'');" +
                "  document.getElementById('roleBUYER').className = 'role-card' + (r==='BUYER'?' selected':'');" +
                "}" +

                "function handleStep1Button() {" +
                "  const name = document.getElementById('loginName').value.trim();" +
                "  const mob = document.getElementById('loginMobile').value.trim();" +
                "  if(!name || mob.length < 10) { alert('Please enter your Full Name and 10-digit Mobile Number.'); return; }" +
                "  if(!otpSent) {" +
                "    otpSent = true;" +
                "    generatedOtp = String(1000 + Math.floor(Math.random()*8999));" +
                "    document.getElementById('otpCodeTxt').innerText = generatedOtp;" +
                "    document.getElementById('otpBanner').style.display = 'flex';" +
                "    document.getElementById('otpInputSection').style.display = 'block';" +
                "    document.getElementById('btnStep1Action').innerText = 'Verify OTP & Proceed to Bank Link →';" +
                "  } else {" +
                "    const entered = document.getElementById('loginOtpInput').value.trim();" +
                "    if(entered.length < 4) { alert('Please enter the 4-digit SMS OTP.'); return; }" +
                "    document.getElementById('otpBanner').style.display = 'none';" +
                "    document.getElementById('step2SimSummary').innerText = 'Verified SIM: +91 ' + mob + ' (' + onboardingSim + ' • ' + onboardingRole + ')';" +
                "    document.getElementById('screenLoginStep1').style.display = 'none';" +
                "    document.getElementById('screenLoginStep2').style.display = 'block';" +
                "  }" +
                "}" +

                "function autoFillOtp() {" +
                "  document.getElementById('loginOtpInput').value = generatedOtp;" +
                "  document.getElementById('otpBanner').style.display = 'none';" +
                "}" +

                "function pickBank(bName, ifsc) {" +
                "  onboardingBank = bName;" +
                "  document.getElementById('bankIfscInput').value = ifsc;" +
                "  ['SBI','HDFC','ICICI','INDIAN','AXIS','CANARA'].forEach(k => {" +
                "    document.getElementById('bnk'+k).className = 'bank-tile' + (bName.startsWith(k) || (k==='INDIAN' && bName==='Indian Bank') ? ' selected' : '');" +
                "  });" +
                "}" +

                "function completeBankLinkAndEnterApp() {" +
                "  const name = document.getElementById('loginName').value.trim();" +
                "  const mob = document.getElementById('loginMobile').value.trim();" +
                "  const acc = document.getElementById('bankAccInput').value.trim();" +
                "  if(acc.length < 4) { alert('Please enter your Bank Account Number or UPI ID.'); return; }" +
                "  AndroidBridge.completeLoginAndBankLink(name, mob, onboardingSim, onboardingRole, onboardingBank, acc);" +
                "  document.getElementById('screenLoginStep2').style.display = 'none';" +
                "  document.getElementById('screenMainApp').style.display = 'block';" +
                "  switchConsumerTab(onboardingRole === 'BUYER' ? 2 : 1);" +
                "  refreshState();" +
                "}" +

                "function logoutToLoginScreen() {" +
                "  otpSent = false;" +
                "  document.getElementById('otpInputSection').style.display = 'none';" +
                "  document.getElementById('loginOtpInput').value = '';" +
                "  document.getElementById('btnStep1Action').innerText = 'Send OTP to Verify SIM →';" +
                "  document.getElementById('screenMainApp').style.display = 'none';" +
                "  document.getElementById('screenLoginStep2').style.display = 'none';" +
                "  document.getElementById('screenLoginStep1').style.display = 'block';" +
                "  refreshState();" +
                "}" +

                "function selectSellAmount(mb) { selectedSellMb = mb; updateSellUI(); }" +

                "function updateSellUI() {" +
                "  const sr = state.sellRate || 6;" +
                "  const payout = (selectedSellMb/1024.0) * sr;" +
                "  document.getElementById('sellPayoutBadge').innerText = '+₹' + payout.toFixed(2);" +
                "  document.getElementById('sTxt512').innerText = 'Get ₹' + (sr*0.5).toFixed(2);" +
                "  document.getElementById('sTxt1024').innerText = 'Get ₹' + (sr*1.0).toFixed(2);" +
                "  document.getElementById('sTxt1536').innerText = 'Get ₹' + (sr*1.5).toFixed(2);" +
                "  [512,1024,1536].forEach(m => document.getElementById('sPill'+m).className = 'sell-pill' + (selectedSellMb===m?' active':''));" +
                "  document.getElementById('btnSellMainCta').innerText = 'Sell ' + (selectedSellMb/1024).toFixed(2) + ' GB & Credit ₹' + payout.toFixed(2) + ' to Bank →';" +

                "  const max = Math.max(1024, state.limitMb || 2048);" +
                "  const rem = state.remMb || 0;" +
                "  const sell = Math.min(rem, selectedSellMb);" +
                "  const keepPct = Math.max(0, ((rem - sell) / max) * 100);" +
                "  const sellPct = Math.max(0, (sell / max) * 100);" +
                "  document.getElementById('barRemainWidth').style.width = keepPct + '%';" +
                "  document.getElementById('barSellWidth').style.width = sellPct + '%';" +
                "}" +

                "function executeSellNow() {" +
                "  const res = AndroidBridge.sellDataNow(selectedSellMb);" +
                "  if(res.startsWith('OK|')) {" +
                "    const p = res.split('|');" +
                "    showReceiptModal('+₹' + p[4], 'Instant IMPS Bank Payout Sent!', `Deposited To: <b>${p[2]}</b><br>Data Sold to Vault: <b>${(selectedSellMb/1024).toFixed(2)} GB (${selectedSellMb} MB)</b><br>OCS Token ID: <b>${p[1]}</b><br>Remaining SIM 4G Balance: <b>${p[3]} MB</b>`, true);" +
                "  } else {" +
                "    showReceiptModal('Notice', 'Cannot Sell Data', res.replace('ERR:',''), false);" +
                "  }" +
                "  refreshState();" +
                "}" +

                "function openUpiPinPad(mb) {" +
                "  if(state.poolMb < mb) {" +
                "    showReceiptModal('Out of Stock', 'Community Data Pool Empty', 'Currently ' + state.poolMb + ' MB in stock.<br><br>Tap <b>⇄ Switch / Logout</b> at the top, log in with a <b>5G Seller SIM</b>, and sell 1.00 GB first!', false);" +
                "    return;" +
                "  }" +
                "  pendingBuyMb = mb; upiPinStr = ''; renderUpiDots();" +
                "  const price = (mb/1024.0) * (state.buyRate || 10);" +
                "  document.getElementById('upiBankHeader').innerText = state.maskedBank.toUpperCase();" +
                "  document.getElementById('upiSubHeader').innerText = 'Recharge +91 ' + state.mobile + ' • ' + (mb/1024).toFixed(2) + ' GB';" +
                "  document.getElementById('upiAmountHeader').innerText = '₹' + price.toFixed(2);" +
                "  document.getElementById('modalUpiPin').style.display = 'flex';" +
                "}" +

                "function tapUpiKey(k) {" +
                "  if(k==='B') upiPinStr = upiPinStr.slice(0,-1);" +
                "  else if(k==='OK') { if(upiPinStr.length===4) completeRecharge(); }" +
                "  else if(upiPinStr.length < 4) {" +
                "    upiPinStr += k; renderUpiDots();" +
                "    if(upiPinStr.length === 4) setTimeout(completeRecharge, 220);" +
                "  }" +
                "  renderUpiDots();" +
                "}" +

                "function renderUpiDots() {" +
                "  let s = '';" +
                "  for(let i=0;i<4;i++) s += (i<upiPinStr.length ? '● ' : '○ ');" +
                "  document.getElementById('upiPinDots').innerText = s.trim();" +
                "}" +

                "function completeRecharge() {" +
                "  closeModal('modalUpiPin');" +
                "  const res = AndroidBridge.buyDataNow(pendingBuyMb, state.operator);" +
                "  if(res.startsWith('OK|')) {" +
                "    const p = res.split('|');" +
                "    showReceiptModal('+' + (pendingBuyMb/1024).toFixed(2) + ' GB', 'Instant Data Recharge Active!', `Recharged Number: <b>+91 ${state.mobile} (${p[3]})</b><br>UPI Amount Debited: <b>₹${p[5]}</b><br>Cross-Network Swap: <b>${p[2]} → ${p[3]}_OCS</b><br>Active SIM 4G Balance: <b>${p[4]} MB</b>`, true);" +
                "    switchConsumerTab(1);" +
                "  } else {" +
                "    showReceiptModal('Failed', 'Recharge Failed', res.replace('ERR:',''), false);" +
                "  }" +
                "  refreshState();" +
                "}" +

                "function switchConsumerTab(idx) {" +
                "  [1,2,3].forEach(i => {" +
                "    document.getElementById('consumerTab'+i).style.display = (i===idx ? 'block' : 'none');" +
                "    document.getElementById('bNav'+i).className = 'b-tab' + (i===idx ? ' active' : '');" +
                "  });" +
                "  refreshState();" +
                "}" +

                /* DISCREET FOUNDER AUTHENTICATION (NEVER SHOWS PASSWORD ON UI) */
                "function openFounderAuthModal() {" +
                "  document.getElementById('founderPinInput').value = '';" +
                "  document.getElementById('modalFounderAuth').style.display = 'flex';" +
                "}" +

                "function verifyFounderLogin() {" +
                "  const pin = document.getElementById('founderPinInput').value.trim();" +
                "  if(AndroidBridge.verifyFounderPin(pin)) {" +
                "    closeModal('modalFounderAuth');" +
                "    document.getElementById('screenLoginStep1').style.display = 'none';" +
                "    document.getElementById('screenMainApp').style.display = 'none';" +
                "    document.getElementById('screenFounderPortal').style.display = 'block';" +
                "    refreshState();" +
                "  } else {" +
                "    alert('Access Denied: Invalid Founder Passcode');" +
                "  }" +
                "}" +

                "function exitFounderPortal() {" +
                "  document.getElementById('screenFounderPortal').style.display = 'none';" +
                "  document.getElementById('screenLoginStep1').style.display = 'block';" +
                "  refreshState();" +
                "}" +

                "function saveFounderPricing() {" +
                "  const s = parseFloat(document.getElementById('admSellIn').value||6);" +
                "  const b = parseFloat(document.getElementById('admBuyIn').value||10);" +
                "  const r = AndroidBridge.adminUpdateRates(s, b);" +
                "  showReceiptModal('₹'+s+' / ₹'+b, 'Live Pricing Updated', r.replace('OK:',''), !r.startsWith('ERR'));" +
                "  refreshState();" +
                "}" +

                "function addFounderCapital() {" +
                "  const a = parseFloat(document.getElementById('admCapIn').value||500);" +
                "  AndroidBridge.adminInjectCapital(a);" +
                "  document.getElementById('admCapIn').value = '';" +
                "  refreshState();" +
                "  showReceiptModal('+₹'+a, 'Reserve Capital Added', 'Credited to Company Reserve Bank Account.', true);" +
                "}" +

                "function triggerMidnightReset() { showReceiptModal('12:00 AM', 'Midnight OCS Reset', AndroidBridge.adminMidnightReset(), true); refreshState(); }" +
                "function triggerFactoryReset() { AndroidBridge.adminFactoryReset(); exitFounderPortal(); }" +

                "function showReceiptModal(big, head, body, ok) {" +
                "  document.getElementById('rcptCircle').innerText = ok ? '✓' : '!';" +
                "  document.getElementById('rcptCircle').style.background = ok ? '#059669' : '#DC2626';" +
                "  document.getElementById('rcptBigVal').innerText = big;" +
                "  document.getElementById('rcptBigVal').style.color = ok ? '#059669' : '#DC2626';" +
                "  document.getElementById('rcptHeading').innerText = head;" +
                "  document.getElementById('rcptBody').innerHTML = body;" +
                "  document.getElementById('modalReceipt').style.display = 'flex';" +
                "}" +

                "function closeModal(id) { document.getElementById(id).style.display = 'none'; }" +

                "setInterval(() => {" +
                "  const d = new Date();" +
                "  const h = String(23 - d.getHours()).padStart(2,'0');" +
                "  const m = String(59 - d.getMinutes()).padStart(2,'0');" +
                "  const s = String(59 - d.getSeconds()).padStart(2,'0');" +
                "  const el = document.getElementById('homeMidnightClock');" +
                "  if(el) el.innerText = `⏳ 12 AM Reset: ${h}h ${m}m ${s}s`;" +
                "}, 1000);" +

                "refreshState();" +
                "</script></body></html>";
    }
}
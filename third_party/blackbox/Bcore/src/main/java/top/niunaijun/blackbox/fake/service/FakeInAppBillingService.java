package top.niunaijun.blackbox.fake.service;

import android.app.IServiceConnection;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import black.android.app.BRIServiceConnectionO;
import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.utils.compat.BuildCompat;

/**
 * Minimal local implementation of Play Store's IInAppBillingService.
 *
 * <p>Binding to the real Play Store from a virtual app fails because the system
 * sees the host package as the caller. This fake service answers the billing
 * handshake and product queries from the guest process so Unity IAP can finish
 * initialization and populate the store. Purchases themselves are granted by
 * the native InitiatePurchase hook.
 */
public final class FakeInAppBillingService extends Binder {
    private static final String TAG = "KIBOX";
    public static final String VENDING_PACKAGE = "com.android.vending";
    public static final String BILLING_ACTION = "com.android.vending.billing.InAppBillingService.BIND";
    public static final String DESCRIPTOR = "com.android.vending.billing.IInAppBillingService";
    private static final String BILLING_SERVICE_CLASS =
            "com.google.android.finsky.billing.iab.InAppBillingService";

    private static final String RESPONSE_CODE = "RESPONSE_CODE";
    private static final String DETAILS_LIST = "DETAILS_LIST";
    private static final String ITEM_ID_LIST = "ITEM_ID_LIST";

    private static final Set<IBinder> FAKE_CONNECTIONS =
            Collections.newSetFromMap(new ConcurrentHashMap<IBinder, Boolean>());

    private static final long DEFAULT_PRICE_MICROS = 999000L;

    // US Play Store price tiers taken from the game's InAppPurchaseItem
    // assets (usdValue), matching the game's native USD analytics currency.
    private static final Map<String, Long> USD_PRICES_MICROS = new HashMap<>();

    static {
        USD_PRICES_MICROS.put("skin_bundle_all", 174990000L);
        USD_PRICES_MICROS.put("skin_bundle_fur", 17990000L);
        USD_PRICES_MICROS.put("skin_bundle_ice", 8990000L);
        USD_PRICES_MICROS.put("skin_bundle_lava", 18990000L);
        USD_PRICES_MICROS.put("skin_bundle_leaf", 1990000L);
        USD_PRICES_MICROS.put("skin_bundle_purple", 38990000L);
        USD_PRICES_MICROS.put("skin_bundle_pyroblaze", 38990000L);
        USD_PRICES_MICROS.put("skin_bundle_salvagers", 25990000L);
        USD_PRICES_MICROS.put("skin_bundle_undead", 25990000L);
        USD_PRICES_MICROS.put("skin_bundle_voltaic", 31990000L);
        USD_PRICES_MICROS.put("sku_10_chests", 24990000L);
        USD_PRICES_MICROS.put("sku_10_chests_basic", 4990000L);
        USD_PRICES_MICROS.put("sku_10_chests_deal", 19990000L);
        USD_PRICES_MICROS.put("sku_10_chests_premium", 49990000L);
        USD_PRICES_MICROS.put("sku_10_chests_silver", 9990000L);
        USD_PRICES_MICROS.put("sku_20_chests", 49990000L);
        USD_PRICES_MICROS.put("sku_20_chests_deal", 39990000L);
        USD_PRICES_MICROS.put("sku_3_chests", 6990000L);
        USD_PRICES_MICROS.put("sku_3_chests_premium", 12990000L);
        USD_PRICES_MICROS.put("sku_50_chests", 99990000L);
        USD_PRICES_MICROS.put("sku_chaos_pack", 17990000L);
        USD_PRICES_MICROS.put("sku_chests_assorted", 7990000L);
        USD_PRICES_MICROS.put("sku_disable_ads", 3990000L);
        USD_PRICES_MICROS.put("sku_disable_ads_pack", 13990000L);
        USD_PRICES_MICROS.put("sku_elemental_pack", 13990000L);
        USD_PRICES_MICROS.put("sku_gems_1", 3490000L);
        USD_PRICES_MICROS.put("sku_gems_2", 11990000L);
        USD_PRICES_MICROS.put("sku_gems_2_sale", 8990000L);
        USD_PRICES_MICROS.put("sku_gems_3", 27990000L);
        USD_PRICES_MICROS.put("sku_gems_4", 49990000L);
        USD_PRICES_MICROS.put("sku_gems_5", 36990000L);
        USD_PRICES_MICROS.put("sku_shadowrath", 6990000L);
        USD_PRICES_MICROS.put("sku_starter_pack", 17990000L);
        USD_PRICES_MICROS.put("sku_starter_pack_2b", 6990000L);
        USD_PRICES_MICROS.put("sku_starter_pack_sale", 14990000L);
        USD_PRICES_MICROS.put("sku_super_pack", 34990000L);
        USD_PRICES_MICROS.put("sku_super_pack_sale", 25990000L);
        USD_PRICES_MICROS.put("sku_ultra_pack", 104990000L);
        USD_PRICES_MICROS.put("sku_ultra_pack_2", 119990000L);
    }

    private final String mGuestPackage;

    private FakeInAppBillingService(String guestPackage) {
        mGuestPackage = guestPackage;
    }

    public static boolean isBillingIntent(Intent intent) {
        if (intent == null || !BILLING_ACTION.equals(intent.getAction())) {
            return false;
        }
        if (intent.getPackage() != null && !VENDING_PACKAGE.equals(intent.getPackage())) {
            return false;
        }
        ComponentName component = intent.getComponent();
        return component == null || VENDING_PACKAGE.equals(component.getPackageName());
    }

    public static boolean bind(Intent intent, IServiceConnection connection) {
        if (connection == null) {
            Log.w(TAG, "Billing bind intercepted with null connection");
            return true;
        }
        String guestPackage = BActivityThread.getAppPackageName();
        if (guestPackage == null) {
            guestPackage = VENDING_PACKAGE;
        }
        final ComponentName component = intent.getComponent() != null
                ? intent.getComponent()
                : new ComponentName(VENDING_PACKAGE, BILLING_SERVICE_CLASS);
        final IServiceConnection target = connection;
        final FakeInAppBillingService service = new FakeInAppBillingService(guestPackage);
        final IBinder token = connection.asBinder();
        FAKE_CONNECTIONS.add(token);
        Log.i(TAG, "Billing bind intercepted for " + guestPackage + "; using local fake service");

        final Looper mainLooper = Looper.getMainLooper();
        if (mainLooper == null) {
            try {
                deliverConnected(target, component, service);
                Log.i(TAG, "Billing fake service connected (no main looper)");
            } catch (Throwable t) {
                Log.e(TAG, "Billing fake service connect failed", t);
            }
            return true;
        }
        new Handler(mainLooper).postDelayed(new Runnable() {
            @Override
            public void run() {
                try {
                    deliverConnected(target, component, service);
                    Log.i(TAG, "Billing fake service connected");
                } catch (Throwable t) {
                    Log.e(TAG, "Billing fake service connect failed", t);
                }
            }
        }, 50);
        return true;
    }

    public static boolean handleUnbind(IServiceConnection connection) {
        if (connection == null) {
            return false;
        }
        boolean fake = FAKE_CONNECTIONS.remove(connection.asBinder());
        if (fake) {
            Log.i(TAG, "Billing unbind intercepted");
        }
        return fake;
    }

    private static void deliverConnected(IServiceConnection connection, ComponentName component,
                                         IBinder service) throws RemoteException {
        if (BuildCompat.isOreo()) {
            BRIServiceConnectionO.get(connection).connected(component, service, false);
        } else {
            connection.connected(component, service);
        }
    }

    @Override
    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
        try {
            data.enforceInterface(DESCRIPTOR);
        } catch (Throwable t) {
            Log.e(TAG, "Billing tx " + code + " rejected: bad interface descriptor", t);
            if (reply != null) {
                try {
                    reply.writeException(new SecurityException("bad billing descriptor"));
                } catch (Throwable ignored) {
                }
            }
            return true;
        }

        try {
            switch (code) {
                case 1:
                case 10: {
                    int apiVersion = data.readInt();
                    String packageName = data.readString();
                    String type = data.readString();
                    if (code == 10) {
                        readOptionalBundle(data);
                    }
                    Log.i(TAG, "Billing isBillingSupported api=" + apiVersion
                            + " type=" + type + " pkg=" + packageName + " -> OK");
                    reply.writeNoException();
                    reply.writeInt(0);
                    return true;
                }
                case 2: {
                    data.readInt();
                    data.readString();
                    String type = data.readString();
                    Bundle request = readOptionalBundle(data);
                    writeBundleReply(reply, buildProductsResponse(request, type, "getSkuDetails"));
                    return true;
                }
                case 901: {
                    data.readInt();
                    data.readString();
                    String type = data.readString();
                    Bundle request = readOptionalBundle(data);
                    readOptionalBundle(data);
                    writeBundleReply(reply,
                            buildProductsResponse(request, type, "queryProductDetails"));
                    return true;
                }
                case 3: {
                    data.readInt();
                    data.readString();
                    String sku = data.readString();
                    String type = data.readString();
                    data.readString();
                    Log.i(TAG, "Billing getBuyIntent sku=" + sku + " type=" + type
                            + " (purchase is handled by native hook)");
                    writeBundleReply(reply, purchaseUnavailableBundle());
                    return true;
                }
                case 8: {
                    data.readInt();
                    data.readString();
                    String sku = data.readString();
                    String type = data.readString();
                    data.readString();
                    readOptionalBundle(data);
                    Log.i(TAG, "Billing getBuyIntentExtraParams sku=" + sku + " type=" + type
                            + " (purchase is handled by native hook)");
                    writeBundleReply(reply, purchaseUnavailableBundle());
                    return true;
                }
                case 4: {
                    data.readInt();
                    data.readString();
                    String type = data.readString();
                    data.readString();
                    Log.i(TAG, "Billing getPurchases type=" + type + " -> empty");
                    writeBundleReply(reply, emptyPurchasesBundle());
                    return true;
                }
                case 11: {
                    data.readInt();
                    data.readString();
                    String type = data.readString();
                    data.readString();
                    readOptionalBundle(data);
                    Log.i(TAG, "Billing getPurchasesExtraParams type=" + type + " -> empty");
                    writeBundleReply(reply, emptyPurchasesBundle());
                    return true;
                }
                case 12: {
                    data.readInt();
                    data.readString();
                    data.readString();
                    readOptionalBundle(data);
                    Log.i(TAG, "Billing consumePurchase -> OK");
                    writeBundleReply(reply, okBundle());
                    return true;
                }
                case 902: {
                    data.readInt();
                    data.readString();
                    data.readString();
                    readOptionalBundle(data);
                    Log.i(TAG, "Billing acknowledgePurchase -> OK");
                    writeBundleReply(reply, okBundle());
                    return true;
                }
                case 5: {
                    data.readInt();
                    data.readString();
                    data.readString();
                    Log.i(TAG, "Billing consumePurchase (legacy) -> OK");
                    reply.writeNoException();
                    reply.writeInt(0);
                    return true;
                }
                case 6:
                case 7:
                case 9: {
                    Log.i(TAG, "Billing tx " + code + " not supported -> error bundle");
                    writeBundleReply(reply, purchaseUnavailableBundle());
                    return true;
                }
                default: {
                    if (reply == null) {
                        Log.i(TAG, "Billing async tx " + code + " ignored");
                        return true;
                    }
                    Log.i(TAG, "Billing unknown tx " + code + " -> error bundle");
                    writeBundleReply(reply, purchaseUnavailableBundle());
                    return true;
                }
            }
        } catch (Throwable t) {
            Log.e(TAG, "Billing tx " + code + " failed", t);
            if (reply != null) {
                try {
                    reply.writeException(new IllegalStateException("billing tx " + code, t));
                } catch (Throwable ignored) {
                }
            }
            return true;
        }
    }

    private static Bundle readOptionalBundle(Parcel data) {
        int present = data.readInt();
        if (present == 0) {
            return null;
        }
        return Bundle.CREATOR.createFromParcel(data);
    }

    private static void writeBundleReply(Parcel reply, Bundle value) {
        reply.writeNoException();
        if (value == null) {
            reply.writeInt(0);
            return;
        }
        reply.writeInt(1);
        value.writeToParcel(reply, 0);
    }

    private Bundle buildProductsResponse(Bundle request, String type, String source) {
        String productType = type == null || type.isEmpty() ? "inapp" : type;
        ArrayList<String> skus = extractSkus(request);
        ArrayList<String> details = new ArrayList<>();
        if (skus != null) {
            for (String sku : skus) {
                if (sku == null || sku.isEmpty()) {
                    continue;
                }
                String json = buildProductJson(sku, productType);
                if (json != null) {
                    details.add(json);
                }
            }
        }
        Bundle result = new Bundle();
        result.putInt(RESPONSE_CODE, 0);
        result.putStringArrayList(DETAILS_LIST, details);
        Log.i(TAG, "Billing " + source + " type=" + productType
                + " skus=" + (skus == null ? "null" : skus.toString())
                + " -> " + details.size() + " details");
        if (skus == null) {
            Log.w(TAG, "Billing " + source + " request missing ITEM_ID_LIST keys="
                    + (request == null ? "null" : request.keySet().toString()));
        }
        return result;
    }

    private static ArrayList<String> extractSkus(Bundle request) {
        if (request == null) {
            return null;
        }
        ArrayList<String> skus = request.getStringArrayList(ITEM_ID_LIST);
        if (skus != null) {
            return skus;
        }
        for (String key : request.keySet()) {
            Object value = request.get(key);
            if (!(value instanceof ArrayList)) {
                continue;
            }
            ArrayList<?> raw = (ArrayList<?>) value;
            ArrayList<String> strings = new ArrayList<>();
            for (Object item : raw) {
                if (item instanceof String) {
                    strings.add((String) item);
                }
            }
            if (!strings.isEmpty()) {
                return strings;
            }
        }
        return null;
    }

    private String buildProductJson(String sku, String type) {
        try {
            JSONObject root = new JSONObject();
            root.put("productId", sku);
            root.put("type", type);
            root.put("title", sku);
            root.put("name", sku);
            root.put("description", "Stick War Legacy item");
            root.put("skuDetailsToken", "kibox_" + sku);

            long priceMicros = priceFor(sku);
            JSONObject offer = new JSONObject();
            offer.put("formattedPrice", formatUsd(priceMicros));
            offer.put("priceAmountMicros", priceMicros);
            offer.put("priceCurrencyCode", "USD");
            offer.put("offerIdToken", "");
            offer.put("offerId", "");
            offer.put("purchaseOptionId", "");
            offer.put("offerType", 0);
            offer.put("offerTags", new JSONArray());
            root.put("oneTimePurchaseOfferDetails", offer);
            return root.toString();
        } catch (Throwable t) {
            Log.e(TAG, "Billing failed to build product json for " + sku, t);
            return null;
        }
    }

    private static long priceFor(String sku) {
        Long price = USD_PRICES_MICROS.get(sku);
        return price != null ? price : DEFAULT_PRICE_MICROS;
    }

    private static String formatUsd(long micros) {
        return String.format(Locale.US, "$%.2f", micros / 1000000.0);
    }

    private static Bundle emptyPurchasesBundle() {
        Bundle result = new Bundle();
        result.putInt(RESPONSE_CODE, 0);
        result.putStringArrayList("INAPP_PURCHASE_ITEM_LIST", new ArrayList<String>());
        result.putStringArrayList("INAPP_PURCHASE_DATA_LIST", new ArrayList<String>());
        result.putStringArrayList("INAPP_DATA_SIGNATURE_LIST", new ArrayList<String>());
        return result;
    }

    private static Bundle okBundle() {
        Bundle result = new Bundle();
        result.putInt(RESPONSE_CODE, 0);
        return result;
    }

    private static Bundle purchaseUnavailableBundle() {
        Bundle result = new Bundle();
        result.putInt(RESPONSE_CODE, 6);
        return result;
    }
}

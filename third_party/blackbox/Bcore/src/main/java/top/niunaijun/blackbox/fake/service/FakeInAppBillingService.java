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
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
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

    // Fallback when no real product details are available: USD $0.00.
    private static final long PRICE_MICROS = 0L;

    private final String mGuestPackage;
    private final IBinder mRemote;

    private FakeInAppBillingService(String guestPackage, IBinder remote) {
        mGuestPackage = guestPackage;
        mRemote = remote;
    }

    public static IBinder wrapRemote(IBinder remote) {
        if (remote == null) {
            return null;
        }
        return new FakeInAppBillingService(null, remote);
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
        final FakeInAppBillingService service = new FakeInAppBillingService(guestPackage, null);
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
        boolean priceQuery = code == 2 || code == 901;
        Parcel remoteRequest = null;
        if (priceQuery && mRemote != null) {
            try {
                int position = data.dataPosition();
                remoteRequest = Parcel.obtain();
                remoteRequest.appendFrom(data, position, data.dataSize() - position);
                remoteRequest.setDataPosition(0);
            } catch (Throwable t) {
                Log.w(TAG, "Billing remote copy failed for tx " + code, t);
                recycleQuietly(remoteRequest);
                remoteRequest = null;
            }
        }
        try {
            data.enforceInterface(DESCRIPTOR);
        } catch (Throwable t) {
            recycleQuietly(remoteRequest);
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
            if (remoteRequest != null) {
                Bundle remoteResponse = queryRemoteProducts(code, remoteRequest);
                if (remoteResponse != null) {
                    writeBundleReply(reply, remoteResponse);
                    return true;
                }
            }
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
        } finally {
            recycleQuietly(remoteRequest);
        }
    }

    private Bundle queryRemoteProducts(int code, Parcel request) {
        Parcel reply = Parcel.obtain();
        try {
            if (!mRemote.transact(code, request, reply, 0)) {
                Log.w(TAG, "Billing remote tx " + code + " returned false; using local fallback");
                return null;
            }
            reply.setDataPosition(0);
            reply.readException();
            Bundle response = readOptionalBundle(reply);
            if (!isUsableProductsResponse(response)) {
                Log.w(TAG, "Billing remote tx " + code + " unusable response; using local fallback");
                return null;
            }
            ArrayList<String> details = response.getStringArrayList(DETAILS_LIST);
            Log.i(TAG, "Billing remote tx " + code + " -> "
                    + (details == null ? 0 : details.size()) + " details");
            return response;
        } catch (Throwable t) {
            Log.w(TAG, "Billing remote tx " + code + " failed; using local fallback", t);
            return null;
        } finally {
            recycleQuietly(reply);
        }
    }

    private static boolean isUsableProductsResponse(Bundle response) {
        if (response == null || response.getInt(RESPONSE_CODE, -1) != 0) {
            return false;
        }
        ArrayList<String> details = response.getStringArrayList(DETAILS_LIST);
        if (details == null || details.isEmpty()) {
            return false;
        }
        for (String detail : details) {
            if (detail == null) {
                return false;
            }
            try {
                if (new JSONObject(detail).length() == 0) {
                    return false;
                }
            } catch (JSONException e) {
                return false;
            }
        }
        return true;
    }

    private static void recycleQuietly(Parcel parcel) {
        if (parcel == null) {
            return;
        }
        try {
            parcel.recycle();
        } catch (Throwable ignored) {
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
            root.put("description", "In-app item");
            root.put("skuDetailsToken", "kibox_" + sku);

            JSONObject offer = new JSONObject();
            offer.put("formattedPrice", "$0.00");
            offer.put("priceAmountMicros", PRICE_MICROS);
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

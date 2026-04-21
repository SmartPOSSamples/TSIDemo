package com.cloudpos.tsidemo;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;

import androidx.activity.EdgeToEdge;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.cloudpos.DeviceException;
import com.cloudpos.POSTerminal;
import com.cloudpos.TerminalSpec;
import com.cloudpos.advance.ext.POSTerminalAdvance;
import com.cloudpos.advance.ext.system.location.ILocationDevice;
import com.cloudpos.tsidemo.aidl.GlobalAidlRequest;
import com.cloudpos.tsidemo.util.LogUtil;
import com.google.gson.GsonBuilder;
import com.wizarpos.payment.aidl.IPaymentPay;
import com.wizarpos.payment.aidl.IPaymentPayCallback;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.StringWriter;
import java.lang.ref.WeakReference;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.locks.ReentrantLock;

public class MainActivity extends Activity implements OnReadCardListener {

    private static final String TAG = "TSIDemo";
    private static final String AIDL_PACKAGE = "com.wizarpos.opc";
    private static final String AIDL_ACTION = "com.wizarpos.payment.aidl.pay";

    // 服务相关
    private IPaymentPay paymentService;
    private ILocationDevice locationDevice;
    private ServiceConnection connection;
    private boolean isServiceBound = false;

    // 霸屏模式
    private boolean isKioskMode = false;

    // 协程模拟相关
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService ioExecutor = Executors.newCachedThreadPool();
    private volatile boolean isProcessing = false;
    private final ReentrantLock transactionMutex = new ReentrantLock();
    // Activity 弱引用
    private final WeakReference<MainActivity> activityWeakReference = new WeakReference<>(this);

    @Override
    public void onReadCard(String token) {
        LogUtil.Companion.d(TAG, "Card token = " + token);
        doTrans(generateReadCardRequest(), false, MainActivity.this);
    }

    @Override
    public void onFailed(String code, String msg) {
        LogUtil.Companion.e(TAG, "RespDesc = " + msg);
        doTrans(generateReadCardRequest(), false, MainActivity.this);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        if(locationDevice == null){
            locationDevice =
                    POSTerminalAdvance.getInstance().getSystemDevice().getLocationManager();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        reBindService();

    }

    private void reBindService() {
        LogUtil.Companion.d(TAG, "==>reBindService==>");
        boolean isServiceExist = App.instance.isAppInstalled(AIDL_PACKAGE);
        if (!isServiceExist) {
            LogUtil.Companion.d(TAG, "service " + AIDL_PACKAGE + " does not exsit");
            return;
        }
        LogUtil.Companion.d(TAG, "==>!isServiceBound:" + (!isServiceBound) + "==>");
        if (!isServiceBound) {
            connection = new ServiceConnection() {
                @Override
                public void onServiceConnected(ComponentName name, IBinder service) {
                    MainActivity activity = activityWeakReference.get();
                    if (activity != null) {
                        activity.paymentService = IPaymentPay.Stub.asInterface(service);
                        LogUtil.Companion.d("bindService", "===>onServiceConnected==>");
                        isServiceBound = true;
                        doTrans(generateReadCardRequest(), false, MainActivity.this);
                    }
                }

                @Override
                public void onServiceDisconnected(ComponentName name) {
                    LogUtil.Companion.d("bindService", "===>onServiceDisconnected==>");
                }
            };
            LogUtil.Companion.d("bindService", "===>start==>");
            Intent intent = new Intent(AIDL_ACTION);
            intent.setPackage(AIDL_PACKAGE);
            bindService(intent, connection, BIND_AUTO_CREATE);
        }
    }

    // 伴生对象中的方法转为静态方法
    public static String getPrettyGsonString(Object data) {
        GsonBuilder gsonBuilder = new GsonBuilder();
        gsonBuilder.setPrettyPrinting();
        StringWriter stringWriter = new StringWriter();
        gsonBuilder.create().toJson(data, stringWriter);
        return stringWriter.toString();
    }

    public void doTrans(@Nullable GlobalAidlRequest request, boolean cancel, OnReadCardListener onReadCardListener) {
        // UI 层面防止点击
        if (isProcessing) return;

        // 在主线程上启动协程的模拟
        mainHandler.post(() -> {
            // 协程层面防止并发
            if (!transactionMutex.tryLock()) return;

            isProcessing = true;
            // 提交 IO 任务，模拟 withContext(Dispatchers.IO)
            ioExecutor.submit(() -> {
                try {
                    if(!locationDevice.isOpened())
                        locationDevice.open(this);
                    LogUtil.Companion.d(TAG, " Latitude : " + locationDevice.getLocation().getLatitude() + ", Longitude : " + locationDevice.getLocation().getLongitude());
                    // 实际业务逻辑（原 withContext 块内的内容）
                    LogUtil.Companion.d(TAG, "==>doTrans==>");
                    LogUtil.Companion.d(TAG, "==>cancel:" + cancel + "==>");
                    LogUtil.Companion.d(TAG, "==>paymentService.isInitialized:" + (paymentService != null) + "==>");

                    try {
                        if (paymentService != null && paymentService.asBinder() != null && paymentService.asBinder().isBinderAlive()) {
                            // 模拟 paymentService.run { ... }
                            if (cancel) {
                                LogUtil.Companion.d("cancelRequest", "request: " + getPrettyGsonString(request));
                                boolean response = paymentService.cancelRequest(getPrettyGsonString(request));
                                LogUtil.Companion.d("cancel Resp", "cancel Resp" + response);
                            }
                            if (request != null) {
                                paymentService.addProcedureCallback(new IPaymentPayCallback.Stub() {
                                    @Override
                                    public void process(int processCode, String processMsg) {
                                        LogUtil.Companion.d("addProcedureCallback", "process: " + processCode + " " + processMsg);
                                    }
                                });

                                // 模拟 GlobalScope.launch(Dispatchers.IO)
                                ioExecutor.submit(() -> {
                                    LogUtil.Companion.d(TAG, "request: " + getPrettyGsonString(request));
                                    String response = null;
                                    try {
                                        response = paymentService.transact(getPrettyGsonString(request));
                                        LogUtil.Companion.d(TAG, "transact Resp" + response);

                                        JSONObject respJson = new JSONObject(response);
                                        boolean transResult = respJson.getBoolean("TransResult");
                                        if(transResult){
                                            onReadCardListener.onReadCard(respJson.getString("CardUniqueId"));
                                        }else{
                                            onReadCardListener.onFailed(respJson.getString("RespCode"), respJson.getString("RespDesc"));
                                        }

                                    } catch (RemoteException | JSONException e) {
                                        e.printStackTrace();
                                    }
                                    isProcessing = false; // 操作完成后重置标志位
                                });
                            }
                        } else {
                            LogUtil.Companion.d(TAG, "paymentService does not initialize or bind");
                            isProcessing = false; // 操作完成后重置标志位
                        }
                    } catch (Exception e) {
                        LogUtil.Companion.e(TAG, e.toString());
                        LogUtil.Companion.e("exception", "" + e);
                        isProcessing = false;
                    }
                } catch (DeviceException e) {
                    e.printStackTrace();
                } finally {
                    // 模拟外部协程的 finally 块
                    isProcessing = false;
                    transactionMutex.unlock();
                }
            });
        });
    }

    private GlobalAidlRequest generateReadCardRequest() {

        GlobalAidlRequest request = new GlobalAidlRequest();
        request.setCallerName("test caller");
        request.setTransType("ReadCard");
        request.setEnableReceipt(true);
        request.setSkipConfirmProcedure(true);
        return request;
    }
}
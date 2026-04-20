package com.cloudpos.tsidemo;

public interface OnReadCardListener {

    void onReadCard(String token);

    void onFailed(String code, String msg);
}

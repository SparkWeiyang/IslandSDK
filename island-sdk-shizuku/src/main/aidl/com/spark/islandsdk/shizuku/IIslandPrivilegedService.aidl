package com.spark.islandsdk.shizuku;

import com.spark.islandsdk.shizuku.IIslandLogCallback;

interface IIslandPrivilegedService {
    void setLogCallback(IIslandLogCallback callback);
    boolean setPackageNetworkingEnabled(int uid, boolean enabled);
}

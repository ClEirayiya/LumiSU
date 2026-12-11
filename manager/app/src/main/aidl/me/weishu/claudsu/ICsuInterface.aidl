// ICsuInterface.aidl
package me.weishu.claudsu;

import android.content.pm.PackageInfo;
import rikka.parcelablelist.ParcelableListSlice;

interface ICsuInterface {
    ParcelableListSlice getPackages(int flags);

    int[] getUserIds();
}
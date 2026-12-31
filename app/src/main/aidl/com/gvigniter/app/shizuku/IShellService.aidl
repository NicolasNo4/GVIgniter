// IShellService.aidl
package com.gvigniter.app.shizuku;

interface IShellService {
    String execCommand(String command);
    int getUid();
    void destroy();
}

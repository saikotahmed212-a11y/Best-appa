package com.example.privilege;

interface IShizukuProbeService {
    void destroy() = 16777114;
    String runCommand(String cmd) = 1;
    String runVerificationProbe() = 2;
}

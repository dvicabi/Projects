package com.feurstagram.extension;

/** Fixed, non-identifying Android exit reason labels; no raw descriptions or traces. */
final class ExitReasonSummary {
    private ExitReasonSummary(){}
    static String label(int reason){
        switch(reason){
            case 0:return "unknown";
            case 1:return "exit_self";
            case 2:return "signaled";
            case 3:return "low_memory";
            case 4:return "java_crash";
            case 5:return "native_crash";
            case 6:return "anr";
            case 7:return "initialization_failure";
            case 8:return "permission_change";
            case 9:return "excessive_resource_usage";
            case 10:return "user_requested";
            case 11:return "user_stopped";
            case 12:return "dependency_died";
            case 13:return "other";
            case 14:return "freezer";
            case 15:return "package_state_change";
            case 16:return "package_updated";
            default:return "unrecognized";
        }
    }
}

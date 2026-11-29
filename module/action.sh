#!/system/bin/sh
MODDIR=${0%/*}
echo "AirPods 助手 · 模块状态（机主用户）"
REPORT="$MODDIR/cache/service-status"
if [ -f "$REPORT" ]; then
    cat "$REPORT"
    STATE=$(sed -n 's/^SERVICE_STATUS=//p' "$REPORT" | head -n 1)
    case "$STATE" in
        WAIT_ANDROID|ANDROID_NOT_READY) echo "正在等候系统和软件包管理器。请重启后解锁再查看。" ;;
        WAIT_OWNER_UNLOCK|OWNER_LOCKED) echo "请解锁机主账户。" ;;
        INSTALLING) echo "正在安装伴侣应用。" ;;
        INSTALL_FAILED) echo "系统拒绝安装。若提示签名不符，模块不会擅自删除原应用。" ;;
        START_REQUESTED) echo "已向系统请求启动；此项不代表耳机已经连接。请在应用中查看权限和连接状态。" ;;
        START_FAILED|PERMISSION_DENIED|MANUAL_NEEDS_PERMISSION) echo "启动或授权被拒绝。请从桌面打开应用并检查系统权限。" ;;
        *) echo "模块未完成启动；请记录上方状态或错误信息以便排查。" ;;
    esac
else
    echo "SERVICE_STATUS=NO_BOOT_REPORT"
    echo "尚无启动记录；请先在 KernelSU 中启用本模块并重启、解锁。"
fi
echo "priv-app 为系统挂载；fallback 为自动安装的普通应用，无系统蓝牙特权。"
echo "manual 为保留的手装应用；请打开应用确认授权。"

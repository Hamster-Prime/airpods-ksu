#!/system/bin/sh
# KernelSU extracts files before sourcing this script (default installer).
ui_print "- AirPods 助手 · 机主用户 (user 0)"
[ "${API:-0}" -ge 30 ] || abort "! 需要 Android 11 (API 30) 及以上版本"
[ -s "$MODPATH/system/priv-app/AirPodsKsu/AirPodsKsu.apk" ] || abort "! 缺少伴侣 APK，请重新下载完整模块"
[ -s "$MODPATH/cleanup.sh" ] || abort "! 缺少清理脚本"
set_perm_recursive "$MODPATH/system" 0 0 0755 0644
for s in service.sh action.sh uninstall.sh cleanup.sh; do
    set_perm "$MODPATH/$s" 0 0 0755
done
ui_print "- 重启并解锁后自动启动；KernelSU 有 system 挂载组件时作为特权应用。"
ui_print "- 无挂载时自动安装普通应用版，不能获得 BLUETOOTH_PRIVILEGED。"
ui_print "- 同签名手装版本可原位更新，保留数据与授权；签名不符不覆盖。"
ui_print "- 管理器「操作」可查看启动/安装错误；禁用或卸载后请重启。"

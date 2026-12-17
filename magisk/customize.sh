#!/system/bin/sh

ui_print "- Installing HideQuestBloat as a privileged system app"
ui_print "- Adding FORCE_STOP_PACKAGES to the priv-app allowlist"

set_perm "$MODPATH/system/priv-app/HideQuestBloat/HideQuestBloat.apk" 0 0 0644
set_perm "$MODPATH/system/etc/permissions/privapp-permissions-dev.hidequestbloat.xml" 0 0 0644

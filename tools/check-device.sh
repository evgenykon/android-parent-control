#!/usr/bin/env bash
# check-device.sh — проверка готовности Redmi/HyperOS к провижинингу Device Owner.
# Запуск: ./tools/check-device.sh   (телефон подключён по USB, включена отладка)
set -uo pipefail

say() { printf '\n=== %s ===\n' "$1"; }
run() { adb shell "$@" 2>/dev/null || echo "(команда недоступна)"; }

if ! command -v adb >/dev/null; then
  echo "adb не найден. Установи: brew install android-platform-tools"; exit 1
fi

DEV=$(adb devices | awk 'NR>1 && $2=="device"{print $1; exit}')
if [ -z "${DEV:-}" ]; then
  echo "Телефон не найден. Проверь USB-кабель, 'Отладка по USB' и подтверди ключ на экране."
  adb devices; exit 2
fi
echo "Устройство: $DEV"

say "Модель и прошивка"
run getprop ro.product.model
run getprop ro.product.device
run getprop ro.build.version.release
run getprop ro.build.version.sdk
run getprop ro.miui.ui.version.name     # HyperOS: "OS2.0" и т.п., MIUI: "V14"
run getprop ro.miui.ui.version.code
run getprop ro.build.version.incremental

say "Device Owner / Device Admin (должно быть пусто)"
run dpm list-owners
run dumpsys device_policy | grep -E "Device Owner|admin=" | head -20

say "Пользователи (нужен ровно один — user 0)"
run pm list users

say "Аккаунты (перед провижинингом должно быть 0)"
run dumpsys account | grep -c "Account {"
run dumpsys account | grep "Account {" | head -10

say "MIUI/HyperOS особенности"
echo -n "miui_optimization = "; run settings get secure miui_optimization
echo -n "install_non_market_apps = "; run settings get secure install_non_market_apps
echo -n "Максимум пользователей: "; run pm get-max-users

say "Флаги, которые нужно включить руками (Developer options)"
cat <<'TXT'
  - Отладка по USB            (USB debugging)
  - Установка через USB       (Install via USB)
  - Отладка по USB (Security settings) — требует Mi-аккаунт
  Затем приложение-владелец: Автозапуск (Autostart) + Батарея -> Без ограничений
TXT

say "Готовность"
USERS=$(adb shell pm list users 2>/dev/null | grep -c "UserInfo{")
ACC=$(adb shell dumpsys account 2>/dev/null | grep -c "Account {")
OWNER=$(adb shell dpm list-owners 2>/dev/null | grep -c "Device Owner")
[ "$USERS" -le 1 ] && echo "OK  пользователей: $USERS" || echo "FAIL пользователей: $USERS (Second space/dual apps нужно убрать)"
[ "$ACC" -eq 0 ] && echo "OK  аккаунтов: 0" || echo "FAIL аккаунтов: $ACC (нужен factory reset)"
[ "$OWNER" -eq 0 ] && echo "OK  device owner свободен" || echo "INFO device owner уже назначен"

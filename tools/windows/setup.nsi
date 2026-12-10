; StreamLah's Windows setup: for the one who installs it, no administrator needed.
; Into %LOCALAPPDATA%\Programs\StreamLah, where the app can also put its own updates.
; Built on a Mac by tools/windows-setup.sh:  makensis -DVERSION=... -DAPPDIR=... -DOUT=... setup.nsi
Unicode true
!include "MUI2.nsh"

Name "StreamLah"
OutFile "${OUT}"
RequestExecutionLevel user
InstallDir "$LOCALAPPDATA\Programs\StreamLah"
InstallDirRegKey HKCU "Software\StreamLah" "InstallDir"
SetCompressor /SOLID lzma
BrandingText "StreamLah ${VERSION}"
VIProductVersion "${NUMERIC}.0"
VIAddVersionKey "ProductName" "StreamLah"
VIAddVersionKey "ProductVersion" "${VERSION}"
VIAddVersionKey "FileDescription" "StreamLah setup"
VIAddVersionKey "FileVersion" "${VERSION}"
VIAddVersionKey "LegalCopyright" "GPL-3.0"

!define MUI_ICON "${ICON}"
!define MUI_UNICON "${ICON}"
!define MUI_ABORTWARNING
!define MUI_FINISHPAGE_RUN "$INSTDIR\StreamLah.exe"
!define MUI_FINISHPAGE_RUN_TEXT "Open StreamLah"

!insertmacro MUI_PAGE_WELCOME
!insertmacro MUI_PAGE_DIRECTORY
!insertmacro MUI_PAGE_COMPONENTS
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_LANGUAGE "English"

Section "StreamLah" Main
  SectionIn RO
  ; One open copy would hold its files: it is asked to close first.
  nsExec::Exec 'taskkill /IM StreamLah.exe'
  Sleep 800
  SetOutPath "$INSTDIR"
  File /r "${APPDIR}\*"
  WriteUninstaller "$INSTDIR\Uninstall StreamLah.exe"
  CreateShortcut "$SMPROGRAMS\StreamLah.lnk" "$INSTDIR\StreamLah.exe"
  WriteRegStr HKCU "Software\StreamLah" "InstallDir" "$INSTDIR"
  !define UNINST "Software\Microsoft\Windows\CurrentVersion\Uninstall\StreamLah"
  WriteRegStr HKCU "${UNINST}" "DisplayName" "StreamLah"
  WriteRegStr HKCU "${UNINST}" "DisplayVersion" "${VERSION}"
  WriteRegStr HKCU "${UNINST}" "Publisher" "Latrixz"
  WriteRegStr HKCU "${UNINST}" "URLInfoAbout" "https://github.com/Latrixz/streamlah"
  WriteRegStr HKCU "${UNINST}" "HelpLink" "https://t.me/streamlah"
  WriteRegStr HKCU "${UNINST}" "DisplayIcon" "$INSTDIR\StreamLah.exe"
  WriteRegStr HKCU "${UNINST}" "UninstallString" '"$INSTDIR\Uninstall StreamLah.exe"'
  WriteRegDWORD HKCU "${UNINST}" "NoModify" 1
  WriteRegDWORD HKCU "${UNINST}" "NoRepair" 1
SectionEnd

Section "Shortcut on the desktop" Desk
  CreateShortcut "$DESKTOP\StreamLah.lnk" "$INSTDIR\StreamLah.exe"
SectionEnd

Section "Uninstall"
  nsExec::Exec 'taskkill /IM StreamLah.exe'
  Sleep 800
  Delete "$SMPROGRAMS\StreamLah.lnk"
  Delete "$DESKTOP\StreamLah.lnk"
  ; Only what setup put there: the folder may have been chosen with other things in it.
  RMDir /r "$INSTDIR\app"
  RMDir /r "$INSTDIR\runtime"
  Delete "$INSTDIR\StreamLah.exe"
  Delete "$INSTDIR\Uninstall StreamLah.exe"
  RMDir "$INSTDIR"
  DeleteRegKey HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\StreamLah"
  DeleteRegKey HKCU "Software\StreamLah"
  DeleteRegKey HKCU "Software\Classes\streamlah"
SectionEnd

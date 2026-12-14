' Opens the Koine Server Monitor with no console window, just the tray icon.
' Close the window to hide it in the tray; right-click the tray icon to exit.
Set fso = CreateObject("Scripting.FileSystemObject")
dir = fso.GetParentFolderName(WScript.ScriptFullName)
extra = ""
If WScript.Arguments.Count > 0 Then extra = " " & WScript.Arguments(0)
CreateObject("WScript.Shell").Run "powershell.exe -NoProfile -WindowStyle Hidden -ExecutionPolicy Bypass -File """ & dir & "\KoineMonitor.ps1""" & extra, 0, False

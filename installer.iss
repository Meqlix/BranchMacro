#ifndef MyAppVersion
  #define MyAppVersion "2.1.0"
#endif

[Setup]
AppId={{9F3A8B2E-4C1D-4E7A-9B5E-2D6F8A1C3E5B}}
AppName=BranchMacro
AppVersion={#MyAppVersion}
AppPublisher=Meqlix
AppPublisherURL=https://github.com/Meqlix/BranchMacro
AppSupportURL=https://github.com/Meqlix/BranchMacro/releases
DefaultDirName={autopf}\BranchMacro
DefaultGroupName=BranchMacro
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
PrivilegesRequiredOverridesAllowed=dialog
OutputDir=publish
OutputBaseFilename=BranchMacro-Setup
SetupIconFile=app.ico
Compression=lzma2
SolidCompression=yes
WizardStyle=modern
CloseApplications=yes
RestartApplications=yes
UninstallDisplayIcon={app}\BranchMacro.exe

[Languages]
Name: "japanese"; MessagesFile: "compiler:Languages\Japanese.isl"

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; Flags: unchecked

[Files]
Source: "publish\BranchMacro.exe"; DestDir: "{app}"; Flags: ignoreversion

[Icons]
Name: "{autoprograms}\BranchMacro"; Filename: "{app}\BranchMacro.exe"
Name: "{autodesktop}\BranchMacro"; Filename: "{app}\BranchMacro.exe"; Tasks: desktopicon

[Run]
Filename: "{app}\BranchMacro.exe"; Description: "{cm:LaunchProgram,BranchMacro}"; Flags: nowait postinstall skipifsilent

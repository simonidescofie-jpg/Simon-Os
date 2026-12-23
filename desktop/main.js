const { app, BrowserWindow, session, shell, Menu, screen } = require('electron');
const path = require('path');

function createWindow() {
  const win = new BrowserWindow({
    // never taller than the screen, so the buttons at the bottom stay in view
    width: 430, height: Math.min(900, screen.getPrimaryDisplay().workAreaSize.height), minWidth: 360, minHeight: 500,
    title: 'Simon OS', icon: path.join(__dirname, 'icon.png'),
    backgroundColor: '#000000', autoHideMenuBar: true,
    webPreferences: { contextIsolation: true, nodeIntegration: false, sandbox: true }
  });
  Menu.setApplicationMenu(null);
  win.loadFile(path.join(__dirname, 'index.html'));
  // F11 = full screen (use Simon OS as your whole screen); Ctrl+Shift+A = start Simon OS when Windows starts
  win.webContents.on('before-input-event', (e, input) => {
    if (input.type !== 'keyDown') return;
    if (input.key === 'F11') { win.setFullScreen(!win.isFullScreen()); e.preventDefault(); }
    if (input.control && input.shift && input.key.toLowerCase() === 'a') {
      const on = !app.getLoginItemSettings().openAtLogin;
      app.setLoginItemSettings({ openAtLogin: on, args: ['--kiosk'] });
      win.setTitle(on ? 'Simon OS (starts with Windows)' : 'Simon OS');
      e.preventDefault();
    }
  });
  if (process.argv.includes('--kiosk')) win.setFullScreen(true);
  // links open in the normal browser, never inside Simon OS
  win.webContents.setWindowOpenHandler(({ url }) => {
    if (/^https?:\/\//.test(url)) shell.openExternal(url);
    return { action: 'deny' };
  });
  win.webContents.on('will-navigate', (e, url) => {
    if (!url.startsWith('file://')) { e.preventDefault(); if (/^https?:\/\//.test(url)) shell.openExternal(url); }
  });
}

app.whenReady().then(() => {
  // camera, microphone and location are asked for by Windows itself; allow the page to use them
  session.defaultSession.setPermissionRequestHandler((wc, permission, cb) => {
    cb(['media', 'geolocation', 'notifications', 'clipboard-sanitized-write', 'fullscreen'].includes(permission));
  });
  createWindow();
  app.on('activate', () => { if (BrowserWindow.getAllWindows().length === 0) createWindow(); });
});
app.on('window-all-closed', () => { if (process.platform !== 'darwin') app.quit(); });

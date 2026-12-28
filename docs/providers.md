# Providers

[← Docs](README.md) · [Main README](../README.md)

| Provider | Sign-in | Status |
|---|---|---|
| **Google Drive** | Choose account → Allow (direct, full My Drive) | ✅ Full sync — [details](google-drive.md) |
| **Nextcloud / ownCloud / WebDAV** | Server URL + username + password/app-password | ✅ Full sync |
| **SFTP** | Password or private key | ✅ Full sync |
| **FTP / FTPS** | Explicit + implicit FTPS | ✅ Full sync |
| **LAN / SMB** | SMB2/3 shares | ✅ Full sync |
| **OneDrive · Dropbox · Box · pCloud · Yandex.Disk** | Your own OAuth Client ID, or paste a token | ✅ Full sync |
| **MEGA** | Account form only | ⚠️ Sync not implemented yet (needs native crypto SDK) |

Credentials/tokens are encrypted on-device (Android Keystore) and transfers go directly device ↔ provider.

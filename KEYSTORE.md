# Release Signing Key

Android needs every APK to have a signing key. Android uses the key to check who made the APK.

If a new APK has the **same key** as the installed app, Android installs it as an update and keeps your data.

If the key is **different**, Android refuses the install. The user must uninstall the old app first. That deletes its saved settings and login.

## What CI does

The build job in `.github/workflows/android-ci.yml` reads three repository secrets:

| Secret name | Value |
|---|---|
| `RELEASE_KEYSTORE_BASE64` | The keystore file, converted to Base64 text |
| `RELEASE_STORE_PASSWORD` | The password that opens the keystore |
| `RELEASE_KEY_PASSWORD` | The password for the key inside it |

- If all three secrets exist, CI signs the release APK with that key. The log says: `Using release keystore from repository secrets.`
- If any secret is missing, CI creates a new random key on each run. The build still succeeds. The log says: `No release keystore secrets configured; generating an ephemeral CI keystore.`

With a random key, every release APK has a different identity. No release can install over another one.

The key alias must be `upload`. This name is hard-coded in `app/build.gradle.kts`.

## Password format

`RELEASE_STORE_PASSWORD` and `RELEASE_KEY_PASSWORD` are plain text. Each secret must hold only the password itself.

- Use one line. Do not add quotes, spaces, or labels like `RELEASE_STORE_PASSWORD=`.
- Use at least 32 random characters. `keytool` only requires 6 characters, but a strong password is better.
- Use letters, digits, and simple symbols. Letters and digits only are the safest choice. They cause no trouble in a shell, in YAML, or when you copy and paste them.
- Use a different password for each secret.

This script makes two strong random passwords with `openssl`:

```bash
STORE_PASSWORD="$(openssl rand -hex 24)"
KEY_PASSWORD="$(openssl rand -hex 24)"
echo "RELEASE_STORE_PASSWORD=$STORE_PASSWORD"
echo "RELEASE_KEY_PASSWORD=$KEY_PASSWORD"
```

`openssl rand -hex 24` gives 48 random characters (0-9 and a-f). Store both passwords in a password manager before you close the terminal. The script shows them only once.

If `openssl` is not installed, use this line on Linux or Git Bash:

```bash
LC_ALL=C tr -dc 'A-Za-z0-9' </dev/urandom | head -c 48; echo
```

## Store the passwords with pass (optional)

If you use the `pass` password manager, save the two passwords as separate entries:

```bash
pass insert personal/pianobar-android/keystore/store_password
pass insert personal/pianobar-android/keystore/key_password
```

Then make the key with this command. `$(pass ...)` gives the password text and removes the line break:

```bash
keytool -genkeypair -v \
  -keystore my-upload-key.jks \
  -storetype JKS \
  -storepass "$(pass personal/pianobar-android/keystore/store_password)" \
  -keypass "$(pass personal/pianobar-android/keystore/key_password)" \
  -alias upload \
  -keyalg RSA -keysize 2048 -validity 10000 \
  -dname "CN=Pianobar,O=Personal,C=US"
```

To copy a secret payload to the clipboard with no extra line break:

```bash
base64 -w0 my-upload-key.jks | wl-copy
pass personal/pianobar-android/keystore/store_password | tr -d '\n' | wl-copy
pass personal/pianobar-android/keystore/key_password | tr -d '\n' | wl-copy
```

## Make a key (if you do not have one)

First make two passwords with the script above. Then use the same variables to make the key. Use the default file name from `app/build.gradle.kts`, `my-upload-key.jks`:

```bash
keytool -genkeypair -v \
  -keystore my-upload-key.jks \
  -storetype JKS \
  -storepass "$STORE_PASSWORD" \
  -keypass "$KEY_PASSWORD" \
  -alias upload \
  -keyalg RSA -keysize 2048 -validity 10000 \
  -dname "CN=Pianobar,O=Personal,C=US"
```

Keep `-storetype JKS`. JKS lets the key password be different from the store password. PKCS12 ignores `-keypass` and uses the store password for both.

Convert the keystore to Base64 text with no line breaks:

```bash
# Linux / Git Bash on Windows
base64 -w0 my-upload-key.jks > my-upload-key.b64

# macOS
base64 -i my-upload-key.jks -o my-upload-key.b64
```

Paste the full text of `my-upload-key.b64` into `RELEASE_KEYSTORE_BASE64`. Paste each password, with no extra text, into its secret.

## Add the secrets

On GitHub: open the repository, then go to **Settings** → **Secrets and variables** → **Actions** → **New repository secret**. Add each of the three names one by one.

## Things to know

- Keep a safe backup of the `.jks` file and both passwords. If you lose the key, you cannot push updates to phones that have the app installed.
- Do not commit the `.jks` file or its password to the repo.
- AI Studio publish is abandoned as of 2026-12-27. If you installed an AI Studio build in the past, it has the AI Studio key. If you publish with a different key, that phone must uninstall the app one time.
- To check the setup, push a `v*` tag and look for `Using release keystore from repository secrets.` in the workflow log. Then download the APK to confirm.

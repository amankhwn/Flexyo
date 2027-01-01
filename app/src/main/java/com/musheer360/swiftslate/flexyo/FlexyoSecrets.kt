package com.musheer360.swiftslate.flexyo

/**
 * Generated at build time from the owner's Flexyo keys.
 * Master secret is used ONLY for offline HMAC-SHA256 activation code verification
 * inside the app; never written to config.json or GitHub.
 */
internal object FlexyoSecrets {
    const val MASTER_SECRET_HEX = "c0dea70f07d089021e9a57b0a31c48dc74c29d52f256c30a60eb45941aee84b9"
    const val XOR_KEY_HEX = "5dcf4ea5345263d91a561cf887835485"

    /** Overridden by SharedPreferences `flexyo_remote` -> `config_url` or at build time. */
    const val DEFAULT_CONFIG_URL: String = "https://raw.githubusercontent.com/amankhwn/flexyo-data/main/config.json"
}

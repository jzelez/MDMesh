# Factory reset protection (FRP)

**Status**: Implemented, verified on one tablet (protocol 1.13). The `FRP_CONFIG_CHANGED` broadcast is sent but its
effect is not observable on a device.

A device owner can make a reset device ask, during setup, for one of the organization's Google accounts
(`DevicePolicyManager.setFactoryResetProtectionPolicy`, Android 11 / API 30). A thief who resets a tablet from recovery
mode then can't finish setup. FRP does not bring the device back under MDMesh: a reset device is enrolled again by QR.

## What enforces it

- Google Play services enforce the policy after an untrusted reset (recovery mode, fastboot). A reset from Settings
  never triggers it when a device owner set the policy (`FactoryResetProtectionPolicy` reference).
- It works only on a device with Play services, and only a Play Protect certified build is known to enforce it. The
  agent can't check certification; it can check that the platform has an FRP agent: without one,
  `get/setFactoryResetProtectionPolicy` throws `UnsupportedOperationException` (AOSP `DevicePolicyManagerService`).
- The platform tells the FRP agent about a new policy itself (`ACTION_RESET_PROTECTION_POLICY_CHANGED`). Google's DPC
  guide also asks for an explicit `com.google.android.gms.auth.FRP_CONFIG_CHANGED` broadcast to
  `com.google.android.gms` after every set and clear, so the agent sends it too (best effort; a failure does not change
  the result).
- A reset from Settings on a Device Owner device is trusted and skips FRP, so pair FRP with the factory reset block.
- A new Google account may not work for FRP for its first 72 hours (Google's DPC guide).
- The policy names Google **account IDs** (the numeric ID), not email addresses. To find one, sign in as that account
  and run the People API `people.get` with `resourceName=people/me` (the "Try this API" panel works): the ID is the
  number in the returned `resourceName` (`people/<id>`).
- `device.wipe` without `WIPE_RESET_PROTECTION_DATA` keeps the FRP data, so a wiped device asks for the accounts too.

## Where it is set

- **Settings → Factory reset protection** (per customer; one customer = the whole server): the Google accounts, 1 to
  10. Each has an account ID (digits only, sent to devices) and an optional email (shown to operators only, so they
  know which account to type at the setup screen; never sent to devices). Use at least two accounts: if nobody can sign
  in to any of them, a reset device can't be set up again. The section warns while only one account is set, and
  reminds that a new account may need 72 hours.
- **Configuration → Security → Factory reset protection**: Not managed / On / Off.
  - Not managed: the device is left as it is.
  - On: the device requires one of the Settings accounts after an untrusted reset. With no accounts in Settings the
    configuration sends nothing (as Not managed): devices keep the accounts they already applied, and the editor says
    so and points to Off. While On, the editor suggests **Factory reset** Block when it is not set to Block.
  - Off: MDMesh clears the policy it set.

## Wire contract (config.apply, protocol 1.13)

Optional section, absent = not managed (older documents keep their revision):

```json
{ "factoryResetProtection": { "accounts": ["117234567890123456789", "109876543210987654321"] } }
```

- `accounts` non-empty: set a policy, enabled, with these accounts, in this order.
- `accounts` empty: clear the policy (`setFactoryResetProtectionPolicy(admin, null)`).
- No `accounts` (`{}`, a misspelled key): `failed`, and the device is left as it is; only an explicit empty list
  clears.
- Result key `factoryResetProtection`: `applied`, `unsupported` (no FRP agent, before Android 11, not Device Owner), or
  `failed: <reason>` (a write or the support check threw, for example a `SecurityException`).
- Capability: policy key `factoryResetProtection` (token `policy.factoryResetProtection`). The agent advertises it
  only as Device Owner on API 30+ when the platform has an FRP agent. It is not a toggle: `policy.apply` with this
  key stays `unsupported`.
- The server sends the section only to a device that advertises the token. Any other device gets the document
  without it, under that document's revision, and counts as in sync: FRP is skipped there. The console marks such a
  device on its page (`configStatus.resetProtectionNotEnforced`). A config.apply queued before the device stopped
  advertising it is delivered without the section too, under the revision of what it gets. Only such a config.apply
  has its stored payload replaced, in the same statement that claims it: when the capability comes back, the full
  document goes out at the next check-in. Every other command, an app.install whose hash is filled in at delivery
  included, keeps the payload it was queued with.
- While a wipe is under way (the agent's wipe hold), the section is not written: its result is `deferred: <reason>`,
  and the rest of the document applies.

## device.wipe

Optional payload (older agents ignore it and keep FRP, as before):

```json
{ "resetProtection": "clear" }
```

- Absent, or any other value: keep FRP (`wipeDevice(0)` / `wipeData(0)`), as today. Right for a lost or stolen
  device.
- `clear`: right for a device you return or reuse. The agent first saves the enabled policy it is about to take off
  next to its wipe hold (the one that keeps Factory reset: Block off during a wipe). If it can't read or save it, the
  command fails and the device is not wiped. Then it clears the policy (if that throws, the saved copy is dropped, the
  result says so, and the wipe goes ahead) and wipes with `WIPE_RESET_PROTECTION_DATA`.
  - If the wipe call throws, the agent sets the saved policy again at once (noted in the result) and drops the copy
    only once that worked.
  - If the call returns and no reset follows (Android 14 can log a failed wipe and return), the hold expires after 10
    minutes and the agent re-applies its configuration as for the factory reset block. When that configuration leaves
    FRP not managed, the saved policy is set again; when it manages FRP, its own setting applies. Either way the copy
    is dropped only after that write was `applied`.
  - While a copy waits, a write that fails keeps it, is reported as `failed` for `factoryResetProtection`, and is
    tried again at the next apply. Where the device no longer supports FRP, the copy is kept and the result is
    `unsupported`, so the document still saves; a later apply tries again. The copy outlives a restart of the agent
    and a reboot; a reset erases it.
- The server refuses `clear` for a device that doesn't advertise `policy.factoryResetProtection`, with the error key
  `error.agent.command.resetProtectionUnsupported` (queue time only): an older agent would ignore it and wipe with FRP
  kept. A queued `clear` wipe whose device stopped advertising it is failed at the check-in instead of delivered, only
  while it is still pending (a check-in that already delivered it keeps it); that result carries an English detail
  (`not delivered: the device no longer advertises policy.factoryResetProtection, …`), not the error key.
- The console's Factory reset dialog has an unchecked option "Also clear factory reset protection", offered only for
  a device that advertises `policy.factoryResetProtection` (older agents ignore the payload). While it is unchecked,
  the dialog says that setup after the wipe is expected to ask for one of the FRP accounts if the device's
  configuration turns FRP on (not yet tried on a device).

## Server and console contract

- `settings.frpAccounts` (TEXT, NULL = none): a JSON array `[{"id":"…","email":"…"}]`, `email` optional.
  `GET /rest/private/settings/resetProtection` (permission `settings`) → `{"accounts": [{"id": "…", "email": "…"}]}`;
  `POST` the same shape (permission `settings`) → validated (`id` `^[0-9]{1,30}$`, `email` blank or one `@` with no
  spaces, at most 254 characters; 1 to 10 after removing blank IDs and repeated IDs, keeping the first; an empty list
  clears) or `error.settings.resetProtection.invalid`. Only the IDs reach devices. The audit log records a save with
  the account IDs only, never the emails.
- `configurations.factoryResetProtection` (VARCHAR, NULL | `on` | `off`), JSON field `factoryResetProtection`;
  copied with the configuration.
- `configStatus` gains `resetProtectionNotEnforced` (boolean): true when the configuration's document carries a
  non-empty `accounts` list and the device lacks `policy.factoryResetProtection`, and `resetProtectionSupported`
  (boolean): true when the device advertises it (the console offers the wipe's clear option only then).

## Verified

On an Oukitel RT8 (`RT8_EEA`, Play Protect certified, Android 14), with a fork build carrying the same change,
2026-12-03:

- The agent advertised `factoryResetProtection`; config.apply reported it `applied`.
- Reset from recovery mode: setup asked for a Google account. Another account was refused ("sign in with one of the
  owner's accounts"); the listed one unlocked setup.
- Reset from Settings: no account asked.
- `device.wipe` with `{"resetProtection":"clear"}` while FRP was on: setup asked for no account.
- Not tried: a `device.wipe` that keeps FRP while it is on (expected to ask, as the FRP data stays).
- With the accounts stored as JSON (an ID and an email each), FRP stayed `applied` and config.apply carried the IDs
  only.

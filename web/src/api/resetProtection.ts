import { apiClient } from './client';
import type { ResetProtectionAccount } from '../data/resetProtection';

// Factory reset protection: the Google accounts a reset device asks for (docs/factory-reset-protection.md).
//   GET  /rest/private/settings/resetProtection → { accounts: [{ id, email? }] }
//   POST the same shape (permission `settings`): 1 to 10 accounts, IDs digits only, email optional; an empty list
//   clears. A refused list answers `error.settings.resetProtection.invalid`. Only the IDs reach devices.

export type { ResetProtectionAccount };

export interface ResetProtectionSettings {
  accounts: ResetProtectionAccount[];
}

/** The refusal of a list the server doesn't take (not digits, a bad email, more than 10). */
export const RESET_PROTECTION_INVALID = 'error.settings.resetProtection.invalid';

const accountOf = (a: unknown): ResetProtectionAccount | null => {
  if (!a || typeof a !== 'object' || !('id' in a)) return null;
  const { id, email } = a as { id: unknown; email?: unknown };
  return typeof email === 'string' && email ? { id: String(id), email } : { id: String(id) };
};

const accountsOf = (data: ResetProtectionSettings | null | undefined): ResetProtectionAccount[] =>
  Array.isArray(data?.accounts) ? data.accounts.flatMap((a) => accountOf(a) ?? []) : [];

/** The accounts set in Settings; [] for none. */
export async function getResetProtection(signal?: AbortSignal): Promise<ResetProtectionAccount[]> {
  return accountsOf(await apiClient.get<ResetProtectionSettings | null>('/private/settings/resetProtection', signal));
}

/** Saves the accounts ([] clears them); answers the list the server kept, or the one sent when it answers none. */
export async function saveResetProtection(accounts: ResetProtectionAccount[]): Promise<ResetProtectionAccount[]> {
  const saved = await apiClient.post<ResetProtectionSettings | null>('/private/settings/resetProtection', { accounts });
  return saved && Array.isArray(saved.accounts) ? accountsOf(saved) : accounts;
}

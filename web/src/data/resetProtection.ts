// Factory reset protection's accounts as Settings edits them: one row per Google account, an ID and an optional email.
// Pure. The server checks the same rules (docs/factory-reset-protection.md): ID `^[0-9]{1,30}$`; email blank or one
// `@` with no spaces, at most 254 characters; 1 to 10 after removing blank IDs and repeated IDs; an empty list clears.

export const MAX_RESET_PROTECTION_ACCOUNTS = 10;
const ACCOUNT_ID = /^[0-9]{1,30}$/;
const EMAIL = /^[^@\s]*@[^@\s]*$/;
const MAX_EMAIL = 254;

/** One account as the server stores it: `email` is for operators only and never reaches devices. */
export interface ResetProtectionAccount {
  id: string;
  email?: string;
}

/** One row of the form, as typed. */
export interface AccountRow {
  id: string;
  email: string;
}

export type AccountsProblem = 'digits' | 'email' | 'noId' | 'tooMany';

export interface ParsedAccounts {
  /** Trimmed, blank rows and repeated IDs left out (the first one kept), in the order written; no blank email. */
  accounts: ResetProtectionAccount[];
  /** What stops a save, or null. */
  problem: AccountsProblem | null;
  /** The IDs (for `digits`) or emails (for `email`) that are wrong. */
  invalid: string[];
}

const validEmail = (email: string) => email.length <= MAX_EMAIL && EMAIL.test(email);

/** The accounts in the form's rows. A row with an email but no ID is a problem: the server would drop its email. */
export function parseAccounts(rows: readonly AccountRow[]): ParsedAccounts {
  const accounts: ResetProtectionAccount[] = [];
  let noId = false;
  for (const row of rows) {
    const id = row.id.trim();
    const email = row.email.trim();
    if (!id) {
      if (email) noId = true;
      continue;
    }
    if (accounts.some((a) => a.id === id)) continue;
    accounts.push(email ? { id, email } : { id });
  }
  const badIds = accounts.filter((a) => !ACCOUNT_ID.test(a.id)).map((a) => a.id);
  if (badIds.length > 0) return { accounts, problem: 'digits', invalid: badIds };
  const badEmails = accounts.flatMap((a) => (a.email && !validEmail(a.email) ? [a.email] : []));
  if (badEmails.length > 0) return { accounts, problem: 'email', invalid: badEmails };
  if (noId) return { accounts, problem: 'noId', invalid: [] };
  if (accounts.length > MAX_RESET_PROTECTION_ACCOUNTS) return { accounts, problem: 'tooMany', invalid: [] };
  return { accounts, problem: null, invalid: [] };
}

/** The form's rows for a saved list. */
export const accountRows = (accounts: readonly ResetProtectionAccount[]): AccountRow[] =>
  accounts.map((a) => ({ id: a.id, email: a.email ?? '' }));

/** Whether two lists hold the same accounts in the same order. */
export const sameAccounts = (a: readonly ResetProtectionAccount[], b: readonly ResetProtectionAccount[]): boolean =>
  a.length === b.length && a.every((x, i) => x.id === b[i].id && (x.email ?? '') === (b[i].email ?? ''));

/** The Factory reset dialog's option that asks the agent to clear factory reset protection (`api/commands`). */
export const CLEAR_RESET_PROTECTION_PARAM = 'resetProtection';

/**
 * The template without the option to clear factory reset protection unless the device's agent advertises it
 * (`configStatus.resetProtectionSupported`): older agents ignore the request and keep the protection.
 */
export function withResetProtectionOption<T extends { params?: ReadonlyArray<{ key: string }> }>(
  template: T,
  resetProtectionSupported: boolean | undefined,
): T {
  if (resetProtectionSupported === true || !template.params?.some((p) => p.key === CLEAR_RESET_PROTECTION_PARAM)) {
    return template;
  }
  return { ...template, params: template.params.filter((p) => p.key !== CLEAR_RESET_PROTECTION_PARAM) } as T;
}

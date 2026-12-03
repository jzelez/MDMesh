import { useEffect, useState } from 'react';
import { defineMessages, FormattedMessage, useIntl } from 'react-intl';
import { ApiError } from '../../api/client';
import {
  getResetProtection,
  RESET_PROTECTION_INVALID,
  saveResetProtection,
  type ResetProtectionAccount,
} from '../../api/resetProtection';
import {
  accountRows,
  MAX_RESET_PROTECTION_ACCOUNTS,
  parseAccounts,
  sameAccounts,
  type AccountRow,
} from '../../data/resetProtection';
import {
  Button,
  Callout,
  Card,
  CardHeader,
  ErrorState,
  Field,
  IconButton,
  IconPlus,
  IconTrash,
  IconWarning,
  Input,
  SkeletonRows,
  useToast,
} from '../../ui';
import './ResetProtectionSection.css';

const PEOPLE_GET = 'https://developers.google.com/people/api/rest/v1/people/get';

type NoValues = Record<string, never>;

const messages = defineMessages<{
  title: NoValues;
  idLabel: NoValues;
  emailLabel: NoValues;
  remove: { n: number };
  thing: NoValues;
  loading: NoValues;
  digits: { ids: string };
  email: { emails: string };
  noId: NoValues;
  tooMany: { max: number };
  refused: { max: number };
  saved: NoValues;
  savedBody: { count: number };
  saveFailed: NoValues;
}>({
  title: { id: 'settings.resetProtection.title', defaultMessage: 'Factory reset protection' },
  idLabel: { id: 'settings.resetProtection.idLabel', defaultMessage: 'Account ID' },
  emailLabel: { id: 'settings.resetProtection.emailLabel', defaultMessage: 'Email (optional)' },
  remove: { id: 'settings.resetProtection.remove', defaultMessage: 'Remove account {n}' },
  thing: { id: 'settings.resetProtection.thing', defaultMessage: 'the factory reset protection accounts' },
  loading: { id: 'settings.resetProtection.loading', defaultMessage: 'Loading the accounts' },
  digits: {
    id: 'settings.resetProtection.digits',
    defaultMessage: 'An account ID is digits only. Check: {ids}',
  },
  email: {
    id: 'settings.resetProtection.email',
    defaultMessage: 'An email has one @ and no spaces. Check: {emails}',
  },
  noId: {
    id: 'settings.resetProtection.noId',
    defaultMessage: 'An account with an email needs its account ID.',
  },
  tooMany: {
    id: 'settings.resetProtection.tooMany',
    defaultMessage: 'At most {max} accounts.',
  },
  refused: {
    id: 'settings.resetProtection.refused',
    defaultMessage: 'The server didn’t take this list: 1 to {max} accounts, account IDs digits only.',
  },
  saved: { id: 'settings.resetProtection.saved', defaultMessage: 'Factory reset protection saved' },
  savedBody: {
    id: 'settings.resetProtection.savedBody',
    defaultMessage:
      '{count, plural, =0 {No accounts: configurations with it On send none, so devices keep the accounts they already applied. To clear them, set those configurations to Off.} one {# account. Devices get it with their configuration.} other {# accounts. Devices get them with their configuration.}}',
  },
  saveFailed: { id: 'settings.resetProtection.saveFailed', defaultMessage: 'Couldn’t save factory reset protection' },
});

const EMPTY_ROW: AccountRow = { id: '', email: '' };

/** The form's rows for a saved list, with one empty row to type in when there are none. */
const rowsFor = (accounts: readonly ResetProtectionAccount[]): AccountRow[] =>
  accounts.length > 0 ? accountRows(accounts) : [EMPTY_ROW];

/**
 * Settings → Factory reset protection: the Google accounts a reset device asks for during setup, each an account ID
 * and an optional email for operators (docs/factory-reset-protection.md). The configurations' Security → Factory
 * reset protection turns it on.
 */
export function ResetProtectionSection({ id }: { id: string }) {
  const intl = useIntl();
  const toast = useToast();
  const titleId = `${id}-title`;
  const errorId = `${id}-error`;
  const [saved, setSaved] = useState<ResetProtectionAccount[] | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [retry, setRetry] = useState(0);
  const [rows, setRows] = useState<AccountRow[]>([EMPTY_ROW]);
  const [busy, setBusy] = useState(false);
  const [serverError, setServerError] = useState<string | null>(null);

  useEffect(() => {
    const controller = new AbortController();
    getResetProtection(controller.signal).then(
      (list) => {
        if (controller.signal.aborted) return;
        setSaved(list);
        setRows(rowsFor(list));
        setLoadError(null);
      },
      (e: unknown) => {
        if (!controller.signal.aborted) setLoadError(e instanceof Error ? e.message : String(e));
      },
    );
    return () => controller.abort();
  }, [retry]);

  const parsed = parseAccounts(rows);
  const max = MAX_RESET_PROTECTION_ACCOUNTS;
  const problem =
    parsed.problem === 'digits'
      ? intl.formatMessage(messages.digits, { ids: parsed.invalid.join(', ') })
      : parsed.problem === 'email'
        ? intl.formatMessage(messages.email, { emails: parsed.invalid.join(', ') })
        : parsed.problem === 'noId'
          ? intl.formatMessage(messages.noId)
          : parsed.problem === 'tooMany'
            ? intl.formatMessage(messages.tooMany, { max })
            : null;
  const error = problem ?? serverError;
  const changed = saved !== null && !sameAccounts(parsed.accounts, saved);
  const idInvalid = (row: AccountRow) =>
    (parsed.problem === 'digits' && parsed.invalid.includes(row.id.trim())) || (parsed.problem === 'noId' && !row.id.trim() && !!row.email.trim());
  const emailInvalid = (row: AccountRow) => parsed.problem === 'email' && parsed.invalid.includes(row.email.trim());

  const edit = (i: number, change: Partial<AccountRow>) => {
    setRows((list) => list.map((row, j) => (j === i ? { ...row, ...change } : row)));
    setServerError(null);
  };
  const remove = (i: number) => {
    setRows((list) => (list.length > 1 ? list.filter((_, j) => j !== i) : [EMPTY_ROW]));
    setServerError(null);
  };

  async function save() {
    if (busy || problem || !changed) return;
    setBusy(true);
    setServerError(null);
    try {
      const list = await saveResetProtection(parsed.accounts);
      setSaved(list);
      setRows(rowsFor(list));
      toast.push('ok', intl.formatMessage(messages.saved), intl.formatMessage(messages.savedBody, { count: list.length }));
    } catch (e) {
      if (e instanceof ApiError && e.message === RESET_PROTECTION_INVALID) {
        setServerError(intl.formatMessage(messages.refused, { max }));
      } else {
        toast.push('err', intl.formatMessage(messages.saveFailed), e instanceof Error ? e.message : String(e));
      }
    } finally {
      setBusy(false);
    }
  }

  return (
    <Card id={id} aria-labelledby={titleId} gap={12} className="v2-settings-card">
      <CardHeader title={intl.formatMessage(messages.title)} titleId={titleId} />
      <p className="v2-settings-frp__intro">
        <FormattedMessage
          id="settings.resetProtection.intro"
          defaultMessage="After a reset from recovery mode, a device whose configuration turns Factory reset protection on asks for one of these Google accounts during setup. Use at least two accounts: if nobody can sign in to any of them, a reset device can’t be set up again."
        />
      </p>
      {loadError ? (
        <ErrorState thing={intl.formatMessage(messages.thing)} detail={loadError} onRetry={() => setRetry((r) => r + 1)} />
      ) : saved === null ? (
        <SkeletonRows count={2} compact label={intl.formatMessage(messages.loading)} />
      ) : (
        <form
          className="v2-settings-frp__form"
          onSubmit={(e) => {
            e.preventDefault();
            void save();
          }}
        >
          {saved.length === 1 ? (
            <Callout tone="warn" icon={<IconWarning size={16} />}>
              <FormattedMessage
                id="settings.resetProtection.onlyOne"
                defaultMessage="Add a second account: if nobody can sign in to the only account, a reset device can’t be set up again."
              />
            </Callout>
          ) : null}
          <ol className="v2-settings-frp__rows">
            {rows.map((row, i) => (
              <li key={i} className="v2-settings-frp__row">
                <Field label={intl.formatMessage(messages.idLabel)} size="sm">
                  <Input
                    mono
                    inputMode="numeric"
                    spellCheck={false}
                    autoComplete="off"
                    value={row.id}
                    disabled={busy}
                    tone={idInvalid(row) ? 'invalid' : 'default'}
                    aria-errormessage={idInvalid(row) ? errorId : undefined}
                    onChange={(e) => edit(i, { id: e.target.value })}
                  />
                </Field>
                <Field label={intl.formatMessage(messages.emailLabel)} size="sm">
                  <Input
                    type="email"
                    spellCheck={false}
                    autoComplete="off"
                    value={row.email}
                    disabled={busy}
                    tone={emailInvalid(row) ? 'invalid' : 'default'}
                    aria-errormessage={emailInvalid(row) ? errorId : undefined}
                    onChange={(e) => edit(i, { email: e.target.value })}
                  />
                </Field>
                <IconButton
                  label={intl.formatMessage(messages.remove, { n: i + 1 })}
                  className="v2-settings-frp__remove"
                  disabled={busy}
                  onClick={() => remove(i)}
                >
                  <IconTrash />
                </IconButton>
              </li>
            ))}
          </ol>
          {error ? (
            <p id={errorId} className="v2-field__error" role="alert">
              {error}
            </p>
          ) : null}
          <p className="v2-settings-frp__help">
            <FormattedMessage
              id="settings.resetProtection.help"
              defaultMessage="An account ID is digits only; at most {max} accounts. To find an ID, sign in as that account and run the People API’s <link>people.get</link> with resourceName <code>people/me</code>: the ID is the number in <code>people/…</code> in the answer. The email is shown here only, so you know which account to type at setup; devices never get it."
              values={{
                max,
                link: (chunks) => (
                  <a href={PEOPLE_GET} target="_blank" rel="noreferrer">
                    {chunks}
                  </a>
                ),
                code: (chunks) => <code>{chunks}</code>,
              }}
            />
          </p>
          <p className="v2-settings-frp__help">
            <FormattedMessage
              id="settings.resetProtection.newAccount"
              defaultMessage="A new Google account may not work for factory reset protection for its first 72 hours."
            />
          </p>
          <div className="v2-settings-frp__actions">
            <Button
              type="button"
              icon={<IconPlus />}
              disabled={busy || rows.length >= max}
              onClick={() => setRows((list) => [...list, EMPTY_ROW])}
            >
              <FormattedMessage id="settings.resetProtection.add" defaultMessage="Add account" />
            </Button>
            <Button type="submit" variant="primary" disabled={busy || !changed || problem !== null}>
              <FormattedMessage id="settings.resetProtection.save" defaultMessage="Save" />
            </Button>
          </div>
        </form>
      )}
    </Card>
  );
}

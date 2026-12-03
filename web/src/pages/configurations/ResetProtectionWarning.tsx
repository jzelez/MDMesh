import { useEffect, useState } from 'react';
import { FormattedMessage } from 'react-intl';
import { Link } from 'react-router';
import { getResetProtection, type ResetProtectionAccount } from '../../api/resetProtection';
import { CORE_SETTINGS } from '../../ext/core/settings';
import { paths } from '../../routes';
import { Callout, IconWarning } from '../../ui';

/**
 * Under Factory reset protection set to On: says when Settings has no Google accounts, as the configuration then
 * sends nothing (nothing while the accounts load, or when they can't be read: a role without `settings`), and
 * suggests Factory reset Block (`disableFactoryReset` true) while it is not set to Block.
 */
export function ResetProtectionWarning({ disableFactoryReset }: { disableFactoryReset: unknown }) {
  const [accounts, setAccounts] = useState<ResetProtectionAccount[] | null>(null);
  useEffect(() => {
    const controller = new AbortController();
    getResetProtection(controller.signal).then(
      (list) => {
        if (!controller.signal.aborted) setAccounts(list);
      },
      () => {
        /* unknown: no warning */
      },
    );
    return () => controller.abort();
  }, []);
  const noAccounts = accounts !== null && accounts.length === 0;
  const suggestFactoryReset = disableFactoryReset !== true;
  if (!noAccounts && !suggestFactoryReset) return null;
  return (
    <>
      {noAccounts ? (
        <Callout tone="warn" icon={<IconWarning size={16} />}>
          <FormattedMessage
            id="config.resetProtection.noAccounts"
            defaultMessage="No Google accounts are set in <link>Settings → Factory reset protection</link>, so this configuration sends none. Devices keep the accounts they already applied; other devices get no protection. To clear it from devices, set this to Off."
            values={{ link: (chunks) => <Link to={`${paths.settings}#${CORE_SETTINGS.resetProtection}`}>{chunks}</Link> }}
          />
        </Callout>
      ) : null}
      {suggestFactoryReset ? (
        <Callout tone="info">
          <FormattedMessage
            id="config.resetProtection.suggestFactoryReset"
            defaultMessage="Set <b>Factory reset</b> to Block: a reset from Settings skips factory reset protection."
            values={{ b: (chunks) => <strong>{chunks}</strong> }}
          />
        </Callout>
      ) : null}
    </>
  );
}

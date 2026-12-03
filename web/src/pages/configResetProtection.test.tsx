// The configuration editor's Security → Factory reset protection: Not managed / On / Off (null / 'on' / 'off'),
// saved as the configuration's `factoryResetProtection`, a warning while On and Settings has no accounts, and the
// suggestion to block Factory reset while On.
import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { AppRoutes } from '../App';
import type { Configuration } from '../api/configurations';
import { renderInConsole, settled, stubApi } from '../test/console';

const ACCOUNTS = '/rest/private/settings/resetProtection';
const NO_ACCOUNTS = /so this configuration sends none\. Devices keep the accounts they already applied.*set this to Off/;
const SUGGEST_RESET = /a reset from Settings skips factory reset protection/;

function open(config: Partial<Configuration>, accounts: Array<{ id: string; email?: string }>) {
  const stored: Configuration = { id: 7, name: 'Warehouse', kioskMode: false, extensions: {}, ...config };
  const puts: Record<string, unknown>[] = [];
  const fetch = stubApi((path, init) => {
    const p = new URL(path, 'http://console').pathname;
    if (p === ACCOUNTS) return { accounts };
    if (p === '/rest/private/configurations' && init?.method === 'PUT') {
      const body = JSON.parse(String(init.body)) as Record<string, unknown>;
      puts.push(body);
      return { ...stored, ...body };
    }
    if (p === '/rest/private/configurations/search') return [stored];
    if (p === `/rest/private/configurations/${stored.id}`) return stored;
    if (p === `/rest/private/configurations/applications/${stored.id}`) return [];
    if (p.startsWith('/rest/private/applications/search')) return [];
    return null;
  });
  renderInConsole(<AppRoutes />, { path: `/configurations/${stored.id}` });
  return { fetch, puts };
}

const control = () => screen.findByRole('radiogroup', { name: 'Factory reset protection' });
const accountReads = (fetch: ReturnType<typeof stubApi>) =>
  fetch.mock.calls.filter(([input]) => new URL(String(input), 'http://console').pathname === ACCOUNTS).length;

describe('Configuration → Security → Factory reset protection', () => {
  it('offers Not managed, On and Off; Not managed is selected for an unset value, and nothing reads the accounts', async () => {
    const { fetch } = open({}, []);
    const group = await control();
    expect(within(group).getAllByRole('radio').map((r) => r.textContent)).toEqual(['Not managed', 'On', 'Off']);
    expect(within(group).getByRole('radio', { name: 'Not managed' }).getAttribute('aria-checked')).toBe('true');
    await settled();
    expect(accountReads(fetch)).toBe(0);
  });

  it('saves On as "on", and warns, with a link to Settings, while Settings has no accounts', async () => {
    const { puts } = open({}, []);
    fireEvent.click(within(await control()).getByRole('radio', { name: 'On' }));
    const warning = (await screen.findByText(NO_ACCOUNTS)).closest('.v2-callout') as HTMLElement;
    expect(within(warning).getByRole('link', { name: 'Settings → Factory reset protection' }).getAttribute('href')).toBe(
      '/settings#reset-protection',
    );
    const bar = screen.getByRole('region', { name: 'Unsaved changes' });
    const save = within(bar).getByRole<HTMLButtonElement>('button', { name: 'Save and apply' });
    await waitFor(() => expect(save.disabled).toBe(false));
    fireEvent.click(save);
    await waitFor(() => expect(puts).toHaveLength(1));
    expect(puts[0].factoryResetProtection).toBe('on');
    await settled();
  });

  it('doesn’t warn when Settings has accounts', async () => {
    const { fetch } = open({ factoryResetProtection: 'on' }, [{ id: '117234567890123456789' }]);
    expect(within(await control()).getByRole('radio', { name: 'On' }).getAttribute('aria-checked')).toBe('true');
    await settled();
    expect(accountReads(fetch)).toBe(1);
    expect(screen.queryByText(NO_ACCOUNTS)).toBeNull();
  });

  it('sets Off and back to Not managed (null)', async () => {
    const { puts } = open({ factoryResetProtection: 'off' }, []);
    const group = await control();
    expect(within(group).getByRole('radio', { name: 'Off' }).getAttribute('aria-checked')).toBe('true');
    expect(screen.queryByText(NO_ACCOUNTS)).toBeNull();
    fireEvent.click(within(group).getByRole('radio', { name: 'Not managed' }));
    const save = within(screen.getByRole('region', { name: 'Unsaved changes' })).getByRole<HTMLButtonElement>('button', {
      name: 'Save and apply',
    });
    await waitFor(() => expect(save.disabled).toBe(false));
    fireEvent.click(save);
    await waitFor(() => expect(puts).toHaveLength(1));
    expect(puts[0].factoryResetProtection).toBeNull();
    await settled();
  });
});

describe('Factory reset protection On: suggests blocking Factory reset', () => {
  it('suggests it while Factory reset isn’t Block', async () => {
    open({ factoryResetProtection: 'on' }, [{ id: '1' }]);
    await control();
    expect(screen.getByText(SUGGEST_RESET)).toBeTruthy();
    await settled();
  });

  it('drops the suggestion once Factory reset is Block', async () => {
    open({ factoryResetProtection: 'on', disableFactoryReset: false }, [{ id: '1' }]);
    await control();
    expect(screen.getByText(SUGGEST_RESET)).toBeTruthy();
    const factoryReset = screen.getByRole('radiogroup', { name: 'Factory reset' });
    fireEvent.click(within(factoryReset).getByRole('radio', { name: 'Block' }));
    expect(screen.queryByText(SUGGEST_RESET)).toBeNull();
    await settled();
  });

  it('suggests nothing while it isn’t On', async () => {
    open({ factoryResetProtection: 'off' }, [{ id: '1' }]);
    await control();
    expect(screen.queryByText(SUGGEST_RESET)).toBeNull();
    await settled();
  });
});

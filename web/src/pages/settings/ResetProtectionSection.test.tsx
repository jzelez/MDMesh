// Settings → Factory reset protection: loads the accounts (an ID and an optional email each), checks them as the
// server does, saves them, warns while only one is saved, and says what a refused list means. Settings shows the
// section only to a role with the `settings` permission.
import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { AppRoutes } from '../../App';
import type { ResetProtectionAccount } from '../../api/resetProtection';
import { ROLES, renderInConsole, settled, stubApi } from '../../test/console';
import { ResetProtectionSection } from './ResetProtectionSection';

const PATH = '/rest/private/settings/resetProtection';
const ONLY_ONE = /Add a second account: if nobody can sign in to the only account/;

type Body = { accounts: ResetProtectionAccount[] };

function serve(accounts: ResetProtectionAccount[], onPost?: (body: Body) => unknown) {
  const posts: Body[] = [];
  const fetch = stubApi((path, init) => {
    if (new URL(path, 'http://console').pathname !== PATH) return null;
    if (init?.method === 'POST') {
      const body = JSON.parse(String(init.body)) as Body;
      posts.push(body);
      return onPost ? onPost(body) : body;
    }
    return { accounts };
  });
  return { fetch, posts };
}

const ids = () => screen.getAllByLabelText('Account ID') as HTMLInputElement[];
const emails = () => screen.getAllByLabelText('Email (optional)') as HTMLInputElement[];

async function open(accounts: ResetProtectionAccount[], onPost?: (body: Body) => unknown) {
  const api = serve(accounts, onPost);
  renderInConsole(<ResetProtectionSection id="reset-protection" />, { path: '/settings' });
  await settled();
  return {
    ...api,
    save: screen.getByRole('button', { name: 'Save' }) as HTMLButtonElement,
    add: screen.getByRole('button', { name: 'Add account' }) as HTMLButtonElement,
  };
}

describe('Settings → Factory reset protection', () => {
  it('shows each saved account as an ID and an email, with how to find an ID and the 72-hour note', async () => {
    const { save } = await open([{ id: '117234567890123456789', email: 'ops@example.com' }, { id: '109876543210987654321' }]);
    expect(ids().map((i) => i.value)).toEqual(['117234567890123456789', '109876543210987654321']);
    expect(emails().map((i) => i.value)).toEqual(['ops@example.com', '']);
    expect(save.disabled).toBe(true);
    const card = document.getElementById('reset-protection') as HTMLElement;
    expect(within(card).getByRole('heading', { name: 'Factory reset protection' })).toBeTruthy();
    expect(card.textContent).toContain('Use at least two accounts');
    expect(card.textContent).toContain('may not work for factory reset protection for its first 72 hours');
    expect(within(card).getByRole('link', { name: 'people.get' }).getAttribute('href')).toBe(
      'https://developers.google.com/people/api/rest/v1/people/get',
    );
    expect(card.textContent).toContain('people/me');
    expect(screen.queryByText(ONLY_ONE)).toBeNull();
  });

  it('starts with one empty row when none is saved, and doesn’t warn', async () => {
    await open([]);
    expect(ids().map((i) => i.value)).toEqual(['']);
    expect(screen.queryByText(ONLY_ONE)).toBeNull();
  });

  it('warns while exactly one account is saved, and stops once a second one is saved', async () => {
    const { add, save, posts } = await open([{ id: '111' }]);
    expect(screen.getByText(ONLY_ONE)).toBeTruthy();
    fireEvent.click(add);
    fireEvent.change(ids()[1], { target: { value: '222' } });
    expect(screen.getByText(ONLY_ONE)).toBeTruthy();
    fireEvent.click(save);
    await waitFor(() => expect(posts).toEqual([{ accounts: [{ id: '111' }, { id: '222' }] }]));
    await settled();
    expect(screen.queryByText(ONLY_ONE)).toBeNull();
  });

  it('saves the trimmed rows without blanks or repeated IDs, an email only where one is typed', async () => {
    const { add, save, posts } = await open([]);
    fireEvent.change(ids()[0], { target: { value: ' 111 ' } });
    fireEvent.change(emails()[0], { target: { value: ' ops@example.com ' } });
    fireEvent.click(add);
    fireEvent.click(add);
    fireEvent.change(ids()[2], { target: { value: '222' } });
    fireEvent.click(add);
    fireEvent.change(ids()[3], { target: { value: '111' } });
    expect(save.disabled).toBe(false);
    fireEvent.click(save);
    await waitFor(() => expect(posts).toEqual([{ accounts: [{ id: '111', email: 'ops@example.com' }, { id: '222' }] }]));
    await settled();
    expect(ids().map((i) => i.value)).toEqual(['111', '222']);
    expect(await screen.findByText('Factory reset protection saved')).toBeTruthy();
  });

  it('removes a row, and saves an empty list, which clears the accounts', async () => {
    const { save, posts } = await open([{ id: '111' }, { id: '222' }]);
    fireEvent.click(screen.getByRole('button', { name: 'Remove account 1' }));
    expect(ids().map((i) => i.value)).toEqual(['222']);
    fireEvent.click(screen.getByRole('button', { name: 'Remove account 1' }));
    expect(ids().map((i) => i.value)).toEqual(['']);
    fireEvent.click(save);
    await waitFor(() => expect(posts).toEqual([{ accounts: [] }]));
    await settled();
  });

  it('names what isn’t digits, a bad email, an email with no ID, and refuses more than 10, before sending', async () => {
    const { add, save, posts } = await open([]);
    fireEvent.change(ids()[0], { target: { value: 'someone@example.com' } });
    expect(screen.getByText('An account ID is digits only. Check: someone@example.com')).toBeTruthy();
    expect(ids()[0].getAttribute('aria-invalid')).toBe('true');
    expect(save.disabled).toBe(true);
    fireEvent.change(ids()[0], { target: { value: '123' } });
    fireEvent.change(emails()[0], { target: { value: 'ops at example' } });
    expect(screen.getByText('An email has one @ and no spaces. Check: ops at example')).toBeTruthy();
    expect(emails()[0].getAttribute('aria-invalid')).toBe('true');
    expect(save.disabled).toBe(true);
    fireEvent.change(emails()[0], { target: { value: '' } });
    fireEvent.click(add);
    fireEvent.change(emails()[1], { target: { value: 'ops@example.com' } });
    expect(screen.getByText('An account with an email needs its account ID.')).toBeTruthy();
    expect(ids()[1].getAttribute('aria-invalid')).toBe('true');
    expect(save.disabled).toBe(true);
    fireEvent.change(emails()[1], { target: { value: '' } });
    for (let i = 2; i < 10; i++) fireEvent.click(add);
    expect(ids()).toHaveLength(10);
    expect(add.disabled).toBe(true);
    expect(posts).toEqual([]);
  });

  it('says what the server’s refusal means', async () => {
    const { fetch, save } = await open([]);
    fetch.mockImplementation(async (input, init) => {
      const refused = init?.method === 'POST' && String(input).endsWith(PATH);
      const body = refused
        ? { status: 'ERROR', message: 'error.settings.resetProtection.invalid', data: null }
        : { status: 'OK', message: null, data: null };
      return new Response(JSON.stringify(body), { status: 200, headers: { 'Content-Type': 'application/json' } });
    });
    fireEvent.change(ids()[0], { target: { value: '123' } });
    fireEvent.click(save);
    expect(
      await screen.findByText('The server didn’t take this list: 1 to 10 accounts, account IDs digits only.'),
    ).toBeTruthy();
    await settled();
  });
});

describe('Settings page: the Factory reset protection section', () => {
  it('shows to a role with the settings permission', async () => {
    serve([]);
    renderInConsole(<AppRoutes />, { path: '/settings', user: ROLES.admin });
    expect(await screen.findByRole('heading', { name: 'Factory reset protection' })).toBeTruthy();
    expect(document.getElementById('reset-protection')).toBeTruthy();
    await settled();
  });

  it('is left out for a role without it', async () => {
    const { fetch } = serve([]);
    renderInConsole(<AppRoutes />, { path: '/settings', user: ROLES.user });
    await screen.findByRole('heading', { name: 'Appearance' });
    await settled();
    expect(document.getElementById('reset-protection')).toBeNull();
    expect(fetch.mock.calls.some(([input]) => String(input).endsWith(PATH))).toBe(false);
  });
});

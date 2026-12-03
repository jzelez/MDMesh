import { describe, expect, it } from 'vitest';
import { ACTION_TEMPLATES } from '../api/commands';
import { accountRows, parseAccounts, sameAccounts, withResetProtectionOption } from './resetProtection';

const row = (id: string, email = '') => ({ id, email });

describe('parseAccounts', () => {
  it('takes the rows trimmed, without blank rows or repeated IDs (the first kept), in the order written', () => {
    expect(
      parseAccounts([
        row(' 117234567890123456789 ', ' ops@example.com '),
        row(''),
        row('109876543210987654321'),
        row('117234567890123456789', 'other@example.com'),
      ]),
    ).toEqual({
      accounts: [{ id: '117234567890123456789', email: 'ops@example.com' }, { id: '109876543210987654321' }],
      problem: null,
      invalid: [],
    });
  });

  it('takes an empty list (it clears the accounts)', () => {
    expect(parseAccounts([row(' ', ' ')])).toEqual({ accounts: [], problem: null, invalid: [] });
  });

  it('names the IDs that aren’t digits: an email, a people/ resource name, more than 30 digits', () => {
    const parsed = parseAccounts([row('someone@example.com'), row('people/123'), row('1'.repeat(31)), row('42')]);
    expect(parsed.problem).toBe('digits');
    expect(parsed.invalid).toEqual(['someone@example.com', 'people/123', '1'.repeat(31)]);
  });

  it('names the emails the server refuses: no @, two, a space, more than 254 characters', () => {
    const long = `${'a'.repeat(250)}@b.cd`;
    const parsed = parseAccounts([row('1', 'nobody'), row('2', 'a@b@c'), row('3', 'a b@c'), row('4', long), row('5', 'ok@x')]);
    expect(parsed.problem).toBe('email');
    expect(parsed.invalid).toEqual(['nobody', 'a@b@c', 'a b@c', long]);
  });

  it('refuses an email without its account ID', () => {
    expect(parseAccounts([row('1'), row('', 'ops@example.com')]).problem).toBe('noId');
  });

  it('takes 10 accounts and refuses 11', () => {
    const rows = (n: number) => Array.from({ length: n }, (_, i) => row(String(1000 + i)));
    expect(parseAccounts(rows(10)).problem).toBeNull();
    expect(parseAccounts(rows(11)).problem).toBe('tooMany');
  });
});

describe('accountRows and sameAccounts', () => {
  it('writes a saved list back as rows, a missing email blank', () => {
    expect(accountRows([{ id: '1', email: 'a@b' }, { id: '2' }])).toEqual([row('1', 'a@b'), row('2')]);
  });

  it('compares IDs and emails in order, a missing email the same as a blank one', () => {
    expect(sameAccounts([{ id: '1' }], [{ id: '1', email: '' }])).toBe(true);
    expect(sameAccounts([{ id: '1', email: 'a@b' }], [{ id: '1' }])).toBe(false);
    expect(sameAccounts([{ id: '1' }, { id: '2' }], [{ id: '2' }, { id: '1' }])).toBe(false);
  });
});

describe('withResetProtectionOption', () => {
  const template = (key: string) => ACTION_TEMPLATES.find((t) => t.key === key)!;
  const keys = (supported: boolean | undefined) =>
    withResetProtectionOption(template('wipe'), supported).params?.map((p) => p.key);
  it('offers clearing factory reset protection only when the agent advertises it', () => {
    expect(keys(true)).toEqual(['resetProtection']);
    expect(keys(false)).toEqual([]);
    expect(keys(undefined)).toEqual([]);
  });
  it('leaves other commands as they are', () => {
    expect(withResetProtectionOption(template('reboot'), false)).toBe(template('reboot'));
  });
});

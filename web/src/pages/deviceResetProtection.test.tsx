// Factory reset protection on the device page: the Factory reset dialog's "Also clear factory reset protection"
// option and the note for a device its configuration can't protect.
import { fireEvent, screen } from '@testing-library/react';
import { useState } from 'react';
import { describe, expect, it, vi } from 'vitest';
import type { ConfigStatus } from '../api/configSync';
import { renderInConsole, settled, stubApi } from '../test/console';
import { withResetProtectionOption } from '../data/resetProtection';
import { ActionDialog, ConfigPanel, TEMPLATE } from './DeviceDetailControl';

const DEVICE = { number: 'WH-1', description: 'Front desk' };

function openWipe() {
  const onSend = vi.fn();
  renderInConsole(<ActionDialog template={TEMPLATE.wipe} device={DEVICE} busy={false} onCancel={() => {}} onSend={onSend} />);
  const option = screen.getByRole('checkbox', { name: 'Also clear factory reset protection' }) as HTMLInputElement;
  const confirm = screen.getByLabelText(/to confirm/) as HTMLInputElement;
  const send = screen.getByRole('button', { name: 'Factory reset' }) as HTMLButtonElement;
  return { onSend, option, confirm, send };
}

const UNCHECKED = /Setup after the reset is expected to ask for one of the factory reset protection accounts/;

describe('Factory reset dialog', () => {
  it('offers the option unchecked, with when to use it and what setup asks while unchecked, and still asks for WIPE', () => {
    const { option, send, confirm } = openWipe();
    expect(option.checked).toBe(false);
    expect(option.getAttribute('aria-describedby')).toBeTruthy();
    const [hintId, uncheckedId] = (option.getAttribute('aria-describedby') as string).split(' ');
    expect(document.getElementById(hintId)?.textContent).toBe(
      'For a device you return or reuse. Leave it off for a lost or stolen device.',
    );
    expect(document.getElementById(uncheckedId)?.textContent).toMatch(UNCHECKED);
    fireEvent.click(option);
    expect(screen.queryByText(UNCHECKED)).toBeNull();
    expect(option.getAttribute('aria-describedby')).toBe(hintId);
    expect(send.disabled).toBe(true);
    fireEvent.change(confirm, { target: { value: 'WIPE' } });
    expect(send.disabled).toBe(false);
  });

  it('sends without the option: the command keeps the protection', () => {
    const { onSend, confirm, send } = openWipe();
    fireEvent.change(confirm, { target: { value: 'WIPE' } });
    fireEvent.click(send);
    expect(onSend).toHaveBeenCalledTimes(1);
    expect(TEMPLATE.wipe.build?.(onSend.mock.calls[0][0])).toEqual({ type: 'device.wipe', requiresCapability: 'device.wipe' });
  });

  it('sends with the option checked: the command clears it', () => {
    const { onSend, option, confirm, send } = openWipe();
    fireEvent.click(option);
    fireEvent.change(confirm, { target: { value: 'WIPE' } });
    fireEvent.click(send);
    expect(TEMPLATE.wipe.build?.(onSend.mock.calls[0][0])?.payload).toBe('{"resetProtection":"clear"}');
  });

  it('asks to confirm again, without the clear, when the option goes away after it was ticked', () => {
    const onSend = vi.fn();
    function Dialog() {
      const [supported, setSupported] = useState(true);
      return (
        <>
          <button type="button" data-testid="lose-support" onClick={() => setSupported(false)} />
          <ActionDialog
            template={withResetProtectionOption(TEMPLATE.wipe, supported)}
            device={DEVICE}
            busy={false}
            onCancel={() => {}}
            onSend={onSend}
          />
        </>
      );
    }
    renderInConsole(<Dialog />);
    fireEvent.click(screen.getByRole('checkbox', { name: 'Also clear factory reset protection' }));
    fireEvent.change(screen.getByLabelText(/to confirm/), { target: { value: 'WIPE' } });
    // The modal hides the rest of the page from the accessibility tree: the agent's support changes behind it.
    fireEvent.click(screen.getByTestId('lose-support'));
    expect(screen.queryByRole('checkbox', { name: 'Also clear factory reset protection' })).toBeNull();
    expect(screen.getByText(/no longer supports clearing factory reset protection/)).toBeTruthy();
    const confirm = screen.getByLabelText(/to confirm/) as HTMLInputElement;
    const send = screen.getByRole('button', { name: 'Factory reset' }) as HTMLButtonElement;
    expect(confirm.value).toBe('');
    expect(send.disabled).toBe(true);
    fireEvent.click(send);
    expect(onSend).not.toHaveBeenCalled();

    // Confirmed anew, the wipe keeps the protection.
    fireEvent.change(confirm, { target: { value: 'WIPE' } });
    fireEvent.click(send);
    expect(onSend).toHaveBeenCalledWith({});
    expect(TEMPLATE.wipe.build?.(onSend.mock.calls[0][0])).toEqual({ type: 'device.wipe', requiresCapability: 'device.wipe' });
  });

  it('drops the warning when the option comes back, and still asks to confirm anew', () => {
    const onSend = vi.fn();
    function Dialog() {
      const [supported, setSupported] = useState(true);
      return (
        <>
          <button type="button" data-testid="toggle-support" onClick={() => setSupported((s) => !s)} />
          <ActionDialog
            template={withResetProtectionOption(TEMPLATE.wipe, supported)}
            device={DEVICE}
            busy={false}
            onCancel={() => {}}
            onSend={onSend}
          />
        </>
      );
    }
    renderInConsole(<Dialog />);
    fireEvent.click(screen.getByRole('checkbox', { name: 'Also clear factory reset protection' }));
    fireEvent.change(screen.getByLabelText(/to confirm/), { target: { value: 'WIPE' } });
    fireEvent.click(screen.getByTestId('toggle-support')); // withdrawn
    fireEvent.change(screen.getByLabelText(/to confirm/), { target: { value: 'WIPE' } });
    fireEvent.click(screen.getByTestId('toggle-support')); // back

    expect(screen.queryByText(/no longer supports clearing factory reset protection/)).toBeNull();
    const option = screen.getByRole('checkbox', { name: 'Also clear factory reset protection' }) as HTMLInputElement;
    expect(option.checked).toBe(false);
    expect((screen.getByLabelText(/to confirm/) as HTMLInputElement).value).toBe('');
    expect((screen.getByRole('button', { name: 'Factory reset' }) as HTMLButtonElement).disabled).toBe(true);
    expect(onSend).not.toHaveBeenCalled();
  });

  it('leaves the option out for a device whose agent can’t clear it, and still wipes', () => {
    const onSend = vi.fn();
    renderInConsole(
      <ActionDialog
        template={withResetProtectionOption(TEMPLATE.wipe, false)}
        device={DEVICE}
        busy={false}
        onCancel={() => {}}
        onSend={onSend}
      />,
    );
    expect(screen.queryByRole('checkbox', { name: 'Also clear factory reset protection' })).toBeNull();
    fireEvent.change(screen.getByLabelText(/to confirm/), { target: { value: 'WIPE' } });
    fireEvent.click(screen.getByRole('button', { name: 'Factory reset' }));
    expect(TEMPLATE.wipe.build?.(onSend.mock.calls[0][0])).toEqual({ type: 'device.wipe', requiresCapability: 'device.wipe' });
  });
});

const status = (over: Partial<ConfigStatus>): ConfigStatus => ({
  configurationId: 3, currentRevision: 'a', appliedRevision: 'a', inSync: true, supported: true,
  lastCommand: { id: 5, status: 'done', detail: '{"revision":"a","outcomes":{"policies.camera":"applied"}}' }, ...over,
});

async function show(s: ConfigStatus) {
  stubApi();
  renderInConsole(
    <ConfigPanel
      status={s}
      configName="Warehouse"
      isDeviceOwner
      androidSdkInt={29}
      busy={false}
      now={Date.now()}
    />,
  );
  await settled();
}

describe('Configuration panel: factory reset protection not enforced', () => {
  const NOTE =
    'Factory reset protection is not enforced on this device. It needs Android 11 or later, Device Owner, Google Play services and an agent that supports it.';

  it('notes it on a device that is still in sync', async () => {
    await show(status({ resetProtectionNotEnforced: true }));
    expect(screen.getByRole('heading', { name: 'Configuration in sync' })).toBeTruthy();
    expect(screen.getByText(NOTE)).toBeTruthy();
  });

  it('says nothing when the server doesn’t flag it', async () => {
    await show(status({}));
    expect(screen.queryByText(NOTE)).toBeNull();
    await show(status({ resetProtectionNotEnforced: false }));
    expect(screen.queryByText(NOTE)).toBeNull();
  });

  it('notes it on the full panel too', async () => {
    await show(status({ appliedRevision: 'b', inSync: false, resetProtectionNotEnforced: true }));
    expect(screen.getByRole('heading', { name: 'Configuration out of sync' })).toBeTruthy();
    expect(screen.getByText(NOTE)).toBeTruthy();
  });
});

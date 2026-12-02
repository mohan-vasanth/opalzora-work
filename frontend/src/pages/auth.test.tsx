import { fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { DEMO_PASSWORD, demoApi } from '../demo/demoApi';
import { renderAt, signIn } from '../test/render';
import { passwordRules } from './ChangePasswordPage';

describe('sign in', () => {
  it('sends anonymous visitors to the sign-in screen', async () => {
    renderAt('/photos');
    expect(await screen.findByText('SIGN IN')).toBeInTheDocument();
    expect(screen.queryByText('Daily Progress Photographs')).not.toBeInTheDocument();
  });

  it('validates the form before calling the server', async () => {
    renderAt('/login');
    await screen.findByText('SIGN IN');
    fireEvent.click(screen.getByRole('button', { name: /sign in/i }));
    expect(screen.getByText('Enter a valid email address.')).toBeInTheDocument();
    expect(screen.getByText('Enter your password.')).toBeInTheDocument();
  });

  it('shows a generic message for wrong credentials and clears the password', async () => {
    const user = userEvent.setup();
    renderAt('/login');
    await screen.findByText('SIGN IN');
    await user.type(screen.getByLabelText('Email'), 'demo@opalzora.test');
    await user.type(screen.getByLabelText('Password'), 'wrong-password');
    await user.click(screen.getByRole('button', { name: /sign in/i }));
    expect(await screen.findByRole('alert')).toHaveTextContent('The email or password is incorrect.');
    expect(screen.getByLabelText('Password')).toHaveValue('');
  });

  it('signs in and lands on Home', async () => {
    const user = userEvent.setup();
    renderAt('/login');
    await screen.findByText('SIGN IN');
    await user.type(screen.getByLabelText('Email'), 'demo@opalzora.test');
    await user.type(screen.getByLabelText('Password'), DEMO_PASSWORD);
    await user.click(screen.getByRole('button', { name: /sign in/i }));
    expect(await screen.findByText('Demo Residence')).toBeInTheDocument();
    expect(screen.getByText('MY HOME')).toBeInTheDocument();
  });

  it('signs out from the account menu', async () => {
    await signIn();
    const user = userEvent.setup();
    renderAt('/');
    await screen.findByText('Demo Residence');
    await user.click(screen.getByRole('button', { name: 'Account menu' }));
    await user.click(screen.getByRole('menuitem', { name: /sign out/i }));
    expect(await screen.findByText('SIGN IN')).toBeInTheDocument();
    expect(await demoApi.me()).toBeNull();
  });
});

describe('first-login password change', () => {
  it('forces a customer with a temporary password to change it before anything else', async () => {
    await signIn('new@opalzora.test');
    renderAt('/live');
    expect(await screen.findByText('Set your password')).toBeInTheDocument();
    expect(screen.queryByText('Live CCTV Access')).not.toBeInTheDocument();
  });

  it('rejects a wrong temporary password, then accepts the right one', async () => {
    await signIn('new@opalzora.test');
    const user = userEvent.setup();
    renderAt('/account/password');
    await screen.findByText('Set your password');

    await user.type(screen.getByLabelText('Temporary password'), 'not-it');
    await user.type(screen.getByLabelText('New password'), 'BrandNew2026');
    await user.type(screen.getByLabelText('Confirm new password'), 'BrandNew2026');
    await user.click(screen.getByRole('button', { name: 'Save new password' }));
    expect(await screen.findByText('Current password is incorrect.')).toBeInTheDocument();

    await user.clear(screen.getByLabelText('Temporary password'));
    await user.type(screen.getByLabelText('Temporary password'), DEMO_PASSWORD);
    await user.click(screen.getByRole('button', { name: 'Save new password' }));
    expect(await screen.findByText(/Password updated/)).toBeInTheDocument();
    await waitFor(async () => expect((await demoApi.me())?.mustChangePassword).toBe(false));
  });

  it('does not submit when the new passwords do not match', async () => {
    await signIn('multi@opalzora.test');
    const user = userEvent.setup();
    renderAt('/account/password');
    await screen.findByText('Change password');
    await user.type(screen.getByLabelText('Current password'), DEMO_PASSWORD);
    await user.type(screen.getByLabelText('New password'), 'BrandNew2026');
    await user.type(screen.getByLabelText('Confirm new password'), 'BrandNew2027');
    await user.click(screen.getByRole('button', { name: 'Save new password' }));
    expect(screen.getByRole('alert')).toHaveTextContent('Please meet all the password requirements below.');
  });
});

describe('password rules', () => {
  it('checks length, letters+numbers, difference and confirmation', () => {
    expect(passwordRules('old', 'short1', 'short1').map((r) => r.ok)).toEqual([false, true, true, true]);
    expect(passwordRules('old', 'onlyletters', 'onlyletters').map((r) => r.ok)).toEqual([true, false, true, true]);
    expect(passwordRules('Same12345678', 'Same12345678', 'Same12345678')[2].ok).toBe(false);
    expect(passwordRules('old', 'GoodPass2026', 'GoodPass2026').every((r) => r.ok)).toBe(true);
  });
});

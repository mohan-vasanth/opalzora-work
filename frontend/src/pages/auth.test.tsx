import { fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import { ApiError } from '../api/errors';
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
    expect(screen.getByText('Enter a valid email address or username.')).toBeInTheDocument();
    expect(screen.getByText('Enter your password.')).toBeInTheDocument();
  });

  it('shows a generic message for wrong credentials and clears the password', async () => {
    const user = userEvent.setup();
    renderAt('/login');
    await screen.findByText('SIGN IN');
    await user.type(screen.getByLabelText('Email or username'), 'demo@opalzora.test');
    await user.type(screen.getByLabelText('Password'), 'wrong-password');
    await user.click(screen.getByRole('button', { name: /sign in/i }));
    expect(await screen.findByRole('alert')).toHaveTextContent('The email, username or password is incorrect.');
    expect(screen.getByLabelText('Password')).toHaveValue('');
  });

  it('signs in and lands on Home', async () => {
    const user = userEvent.setup();
    renderAt('/login');
    await screen.findByText('SIGN IN');
    await user.type(screen.getByLabelText('Email or username'), 'demo@opalzora.test');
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

describe('first-time account setup', () => {
  it('requires setup, explains invalid and duplicate values, then permits username sign-in with the new password', async () => {
    await demoApi.logout();
    const user = userEvent.setup();
    const completeAccountSetup = vi.fn(demoApi.completeAccountSetup).mockRejectedValueOnce(
      new ApiError('CONFLICT', 'Choose a different username.', 409, { username: 'This username is already in use.' }),
    );
    renderAt('/photos', { ...demoApi, completeAccountSetup });

    await screen.findByText('SIGN IN');
    fireEvent.change(screen.getByLabelText('Email or username'), { target: { value: 'setup@opalzora.test' } });
    fireEvent.change(screen.getByLabelText('Password', { exact: true }), { target: { value: DEMO_PASSWORD } });
    await user.click(screen.getByRole('button', { name: 'Sign in' }));
    expect(await screen.findByRole('heading', { name: 'First-Time Account Setup' })).toBeInTheDocument();
    expect(screen.queryByText('Daily Progress Photographs')).not.toBeInTheDocument();
    await expect(demoApi.listProjects()).rejects.toMatchObject({ status: 403 });
    await expect(demoApi.changePassword(DEMO_PASSWORD, 'LegacyAlternate42')).rejects.toMatchObject({ status: 403 });

    const username = screen.getByLabelText('New Username');
    const password = screen.getByLabelText('New Password', { exact: true });
    const confirm = screen.getByLabelText('Confirm New Password');
    const submit = screen.getByRole('button', { name: 'Complete account setup' });
    fireEvent.change(username, { target: { value: '.invalid' } });
    fireEvent.change(password, { target: { value: 'short1' } });
    fireEvent.change(confirm, { target: { value: 'wrong' } });
    await user.click(submit);
    expect(username).toHaveAttribute('aria-invalid', 'true');
    expect(screen.getByText('Use at least 10 characters.')).toBeInTheDocument();
    expect(screen.getByText('The new passwords must match.')).toBeInTheDocument();
    expect(completeAccountSetup).not.toHaveBeenCalled();

    fireEvent.change(username, { target: { value: 'already-used' } });
    fireEvent.change(password, { target: { value: 'Permanent2026' } });
    fireEvent.change(confirm, { target: { value: 'Permanent2026' } });
    await user.click(submit);
    expect(await screen.findByText('This username is already in use.')).toBeInTheDocument();

    fireEvent.change(username, { target: { value: 'My.Home-42' } });
    await user.click(submit);
    expect(await screen.findByText('No project is linked to your account yet')).toBeInTheDocument();
    expect(await demoApi.me()).toMatchObject({
      email: 'setup@opalzora.test', username: 'my.home-42', mustChangePassword: false, mustCompleteAccountSetup: false,
    });

    await user.click(screen.getByRole('button', { name: 'Account menu' }));
    await user.click(screen.getByRole('menuitem', { name: /sign out/i }));
    await screen.findByText('SIGN IN');
    const identifier = screen.getByLabelText('Email or username');
    const loginPassword = screen.getByLabelText('Password', { exact: true });
    fireEvent.change(identifier, { target: { value: 'MY.HOME-42' } });
    fireEvent.change(loginPassword, { target: { value: DEMO_PASSWORD } });
    await user.click(screen.getByRole('button', { name: 'Sign in' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('The email, username or password is incorrect.');
    fireEvent.change(identifier, { target: { value: 'setup@opalzora.test' } });
    fireEvent.change(loginPassword, { target: { value: 'Permanent2026' } });
    await user.click(screen.getByRole('button', { name: 'Sign in' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('The email, username or password is incorrect.');
    fireEvent.change(identifier, { target: { value: 'MY.HOME-42' } });
    fireEvent.change(loginPassword, { target: { value: 'Permanent2026' } });
    await user.click(screen.getByRole('button', { name: 'Sign in' }));
    expect(await screen.findByText('No project is linked to your account yet')).toBeInTheDocument();
    await demoApi.logout();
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

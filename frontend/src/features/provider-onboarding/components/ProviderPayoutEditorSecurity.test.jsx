
/* @vitest-environment jsdom */

import { describe, expect, it, vi } from 'vitest'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'

import { PayoutEditor } from './ProviderManagementDialogs'

const savedPayout = {
  configured: true,
  bankName: 'Seylan Bank',
  accountHolderName: 'Yara S',
  maskedAccountNumber: '************3475',
}

function renderEditor(payout = savedPayout) {
  const onSave = vi.fn()

  render(
    <PayoutEditor
      payout={payout}
      loading={false}
      error=""
      onCancel={vi.fn()}
      onSave={onSave}
    />,
  )

  return onSave
}

describe('WP02 payout details security and editing', () => {
  it('shows an aligned, read-only masked account', () => {
    renderEditor()

    const savedAccount = screen.getByRole('textbox', {
      name: /saved account number/i,
    })

    expect(savedAccount.value).toBe('••••••••••••3475')
    expect(savedAccount.readOnly).toBe(true)

    expect(
      screen.getByRole('button', {
        name: 'Save changes',
      }).disabled,
    ).toBe(true)
  })

  it('allows bank-name changes without replacing the account', async () => {
    const user = userEvent.setup()
    const onSave = renderEditor()

    const bankName = screen.getByRole('textbox', {
      name: /bank name/i,
    })

    await user.clear(bankName)
    await user.type(bankName, 'Commercial Bank')

    const save = screen.getByRole('button', {
      name: 'Save changes',
    })

    expect(save.disabled).toBe(false)

    await user.click(save)

    expect(onSave).toHaveBeenCalledWith({
      bankName: 'Commercial Bank',
      accountHolderName: 'Yara S',
    })
  })

  it('requires a valid number when replacing the account', async () => {
    const user = userEvent.setup()
    const onSave = renderEditor()

    await user.click(
      screen.getByRole('button', {
        name: 'Change account number',
      }),
    )

    const accountInput = screen.getByRole('textbox', {
      name: /new account number/i,
    })

    const save = screen.getByRole('button', {
      name: 'Save changes',
    })

    expect(save.disabled).toBe(true)

    await user.type(accountInput, '12345')

    expect(save.disabled).toBe(true)

    await user.type(accountInput, '6789012')

    expect(save.disabled).toBe(false)

    await user.click(save)

    expect(onSave).toHaveBeenCalledWith({
      bankName: 'Seylan Bank',
      accountHolderName: 'Yara S',
      accountNumber: '123456789012',
    })
  })

  it('restores the saved account when replacement is cancelled', async () => {
    const user = userEvent.setup()
    const onSave = renderEditor()

    await user.click(
      screen.getByRole('button', {
        name: 'Change account number',
      }),
    )

    await user.type(
      screen.getByRole('textbox', {
        name: /new account number/i,
      }),
      '123456789012',
    )

    await user.click(
      screen.getByRole('button', {
        name: 'Keep saved account number',
      }),
    )

    expect(
      screen.getByRole('textbox', {
        name: /saved account number/i,
      }).value,
    ).toBe('••••••••••••3475')

    expect(
      screen.getByRole('button', {
        name: 'Save changes',
      }).disabled,
    ).toBe(true)

    expect(onSave).not.toHaveBeenCalled()
  })

  it('rejects unsupported account-number characters instead of silently removing them', async () => {
    const user = userEvent.setup()
    const onSave = renderEditor()

    await user.click(
      screen.getByRole('button', {
        name: 'Change account number',
      }),
    )

    const accountInput = screen.getByRole('textbox', {
      name: /new account number/i,
    })

    const save = screen.getByRole('button', {
      name: 'Save changes',
    })

    await user.type(accountInput, '123abc-456 7890')

    // Unsupported characters must not be silently stripped,
    // potentially changing an invalid financial identifier.
    expect(accountInput.value).toBe('123abc-456 7890')

    // The invalid account number must not be submitted.
    expect(save.disabled).toBe(true)

    await user.click(save)

    expect(onSave).not.toHaveBeenCalled()
  })

  it('rejects account numbers longer than 34 digits without silently truncating them', async () => {
    const user = userEvent.setup()
    const onSave = renderEditor()

    await user.click(
      screen.getByRole('button', {
        name: 'Change account number',
      }),
    )

    const accountInput = screen.getByRole('textbox', {
      name: /new account number/i,
    })

    const save = screen.getByRole('button', {
      name: 'Save changes',
    })

    const oversizedNumber = '12345678901234567890123456789012345'

    await user.type(accountInput, oversizedNumber)

    // Oversized identifiers must be rejected rather than saved
    // as a different, truncated account number.
    expect(save.disabled).toBe(true)

    await user.click(save)

    expect(onSave).not.toHaveBeenCalled()
  })

  it('normalizes supported separators and preserves leading zeros', async () => {
    const user = userEvent.setup()
    const onSave = renderEditor()

    await user.click(
      screen.getByRole('button', {
        name: 'Change account number',
      }),
    )

    const accountInput = screen.getByRole('textbox', {
      name: /new account number/i,
    })

    const save = screen.getByRole('button', {
      name: 'Save changes',
    })

    await user.type(accountInput, '0012-3456 7890')

    expect(save.disabled).toBe(false)

    await user.click(save)

    expect(onSave).toHaveBeenCalledWith({
      bankName: 'Seylan Bank',
      accountHolderName: 'Yara S',
      accountNumber: '001234567890',
    })
  })

  it('allows only letters and spaces in account-holder names', async () => {
    const user = userEvent.setup()
    const onSave = renderEditor()

    const holderInput = screen.getByRole('textbox', {
      name: /account holder name/i,
    })

    await user.clear(holderInput)
    await user.type(holderInput, 'Yara123@! S')

    expect(holderInput.value).toBe('Yara S')

    await user.click(
      screen.getByRole('button', {
        name: 'Save changes',
      }),
    )

    // The sanitized name matches the saved value.
    // No actual changes should be submitted.
    expect(onSave).not.toHaveBeenCalled()
  })

  it('supports Unicode letters in account-holder names', async () => {
    const user = userEvent.setup()
    const onSave = renderEditor()

    const holderInput = screen.getByRole('textbox', {
      name: /account holder name/i,
    })

    await user.clear(holderInput)
    await user.type(holderInput, 'නිමල් පෙරේරා')

    expect(holderInput.value).toBe('නිමල් පෙරේරා')

    await user.click(
      screen.getByRole('button', {
        name: 'Save changes',
      }),
    )

    expect(onSave).toHaveBeenCalledWith({
      bankName: 'Seylan Bank',
      accountHolderName: 'නිමල් පෙරේරා',
    })
  })
})

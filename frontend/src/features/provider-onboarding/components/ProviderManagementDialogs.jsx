
import { useMemo, useState } from 'react'
import { Button, Checkbox, Input, Modal, Radio } from '../../../shared/components/forms'
import { InlineMessage, useToast } from '../../../shared/components/feedback'

import {
  pauseMyProviderProfile,
  reactivateMyProviderProfile,
  updateMyProviderPayoutDetails,
  updateProviderProfile,
} from '../services/providerProfileApi'

import ProviderFeatureIcon from './ProviderFeatureIcon'
import styles from '../providerManagement.module.css'

const EMPTY_PAYOUT = {
  bankName: '',
  accountHolderName: '',
  accountNumber: '',
}

// Allow letters and spaces, including Sinhala/Tamil vowel marks.
// Digits and punctuation are not accepted in account-holder names.
const INVALID_NAME_CHARACTERS = /[^\p{L}\p{M} ]/gu
const VALID_ACCOUNT_HOLDER_NAME =
  /^[\p{L}\p{M}]+(?: [\p{L}\p{M}]+)*$/u

// F2: Do not silently alter financial identifiers.
// Spaces and hyphens are allowed only as formatting.
function validateAccountNumber(value) {
  if (!value.trim()) {
    return 'Enter an account number.'
  }

  if (/[^0-9 -]/.test(value)) {
    return 'Use digits only. Spaces and hyphens may separate digits; letters and other symbols are not allowed.'
  }

  const digits = value.replace(/[ -]/g, '')

  if (digits.length < 6) {
    return 'Enter at least 6 digits.'
  }

  if (digits.length > 34) {
    return 'Enter no more than 34 digits.'
  }

  return ''
}

function normalizeAccountNumber(value) {
  return value.replace(/[ -]/g, '')
}

function Footer({
  loading,
  cancel,
  label = 'Save changes',
  disabled = false,
}) {
  return (
    <div className={styles.footer}>
      <Button variant="outline" onClick={cancel} disabled={loading}>
        Cancel
      </Button>

      <Button
        type="submit"
        loading={loading}
        disabled={loading || disabled}
      >
        {label}
      </Button>
    </div>
  )
}

export function ServicesEditor({
  profile,
  categories,
  provinces,
  loading,
  onSave,
  onCancel,
  error,
}) {
  const [categoryIds, setCategoryIds] = useState(
    () => [...(profile.categoryIds ?? [])],
  )

  const [districts, setDistricts] = useState(
    () => [...(profile.serviceAreaDistricts ?? [])],
  )

  const [attemptedSave, setAttemptedSave] = useState(false)

  const availableDistricts = useMemo(
    () => new Set(
      provinces.flatMap((province) => province.districts ?? []),
    ),
    [provinces],
  )

  const invalidDistricts = districts.filter(
    (district) => !availableDistricts.has(district),
  )

  const categorySet = new Set(categoryIds)
  const districtSet = new Set(districts)

  function toggle(current, setCurrent, value, checked) {
    setCurrent(
      checked
        ? [...new Set([...current, value])]
        : current.filter((item) => item !== value),
    )
  }

  return (
    <form
      className={styles.form}
      onSubmit={(event) => {
        event.preventDefault()
        setAttemptedSave(true)

        if (
          categoryIds.length > 0 &&
          districts.length > 0 &&
          !invalidDistricts.length
        ) {
          onSave({ categoryIds, serviceAreaDistricts: districts })
        }
      }}
    >
      <div className={styles.fieldGroup}>
        <h3>Service categories</h3>
        <p>Select the categories that best represent your services.</p>

        <details className={styles.dropdown}>
          <summary>
            {categoryIds.length
              ? `${categoryIds.length} categories selected`
              : 'Select service categories'}
          </summary>

          <div className={styles.optionGrid}>
            {categories.map((category) => (
              <Checkbox
                key={category.id}
                label={category.name}
                checked={categorySet.has(category.id)}
                disabled={loading}
                onChange={(event) => toggle(
                  categoryIds,
                  setCategoryIds,
                  category.id,
                  event.target.checked,
                )}
              />
            ))}

            {!categories.length && (
              <p>No categories available. Try again later.</p>
            )}
          </div>
        </details>

        {categoryIds.length === 0 && (
          <InlineMessage variant="error">
            Select at least one service category to save your services.
          </InlineMessage>
        )}

        {!!categoryIds.length && (
          <div className={styles.chips}>
            {categoryIds.map((id) => {
              const name = categories.find(
                (category) => category.id === id,
              )?.name ?? id

              return (
                <button
                  key={id}
                  type="button"
                  className={styles.chip}
                  disabled={loading}
                  onClick={() => setCategoryIds(
                    categoryIds.filter((item) => item !== id),
                  )}
                >
                  {name} ×
                </button>
              )
            })}
          </div>
        )}
      </div>

      <div className={styles.fieldGroup}>
        <h3>Service-area districts</h3>
        <p>Select the districts where customers can request your services.</p>

        <details className={styles.dropdown}>
          <summary>
            {districts.length
              ? `${districts.length} districts selected`
              : 'Select service areas'}
          </summary>

          <div className={styles.provinces}>
            {provinces.map((province) => (
              <section key={province.name}>
                <h4>{province.name}</h4>

                <div className={styles.optionGrid}>
                  {(province.districts ?? []).map((district) => (
                    <Checkbox
                      key={district}
                      label={district}
                      checked={districtSet.has(district)}
                      disabled={loading}
                      onChange={(event) => toggle(
                        districts,
                        setDistricts,
                        district,
                        event.target.checked,
                      )}
                    />
                  ))}
                </div>
              </section>
            ))}
          </div>
        </details>

        {attemptedSave && districts.length === 0 && (
          <InlineMessage variant="error">
            Select at least one service-area district to save your services.
          </InlineMessage>
        )}

        {invalidDistricts.length > 0 && (
          <InlineMessage variant="error">
            Previously saved service areas need to be updated before saving:
            {' '}{invalidDistricts.join(', ')}.
          </InlineMessage>
        )}
      </div>

      {error && <InlineMessage variant="error">{error}</InlineMessage>}

      <Footer
        cancel={onCancel}
        loading={loading}
        disabled={
          categoryIds.length === 0 ||
          districts.length === 0 ||
          !categories.length ||
          !provinces.length ||
          !!invalidDistricts.length
        }
      />
    </form>
  )
}

export function PayoutEditor({
  payout,
  loading,
  error,
  onCancel,
  onSave,
}) {
  const configured = Boolean(payout?.configured)

  const [form, setForm] = useState(() => ({
    ...EMPTY_PAYOUT,
    bankName: payout?.bankName ?? '',
    accountHolderName: payout?.accountHolderName ?? '',
  }))

  const [replaceAccountNumber, setReplaceAccountNumber] = useState(
    !configured,
  )

  const change = (key, value) => {
    setForm((current) => ({ ...current, [key]: value }))
  }

  const handleAccountHolderChange = (event) => {
    const cleaned = event.target.value
      .replace(INVALID_NAME_CHARACTERS, '')
      .replace(/ {2,}/g, ' ')
      .slice(0, 150)

    change('accountHolderName', cleaned)
  }

  const handleAccountNumberChange = (event) => {
    // Preserve the actual input so invalid characters and excessive
    // lengths are visible and produce an explicit validation error.
    change('accountNumber', event.target.value)
  }

  const bankName = form.bankName.trim()
  const accountHolderName = form.accountHolderName
    .trim()
    .replace(/ +/g, ' ')

  const accountHolderValid =
    VALID_ACCOUNT_HOLDER_NAME.test(accountHolderName)

  const accountNumberError = validateAccountNumber(form.accountNumber)
  const newAccountValid = !accountNumberError

  const accountNumberRequired = !configured || replaceAccountNumber

  const accountIsValid =
    !accountNumberRequired || newAccountValid

  const detailsChanged =
    bankName !== (payout?.bankName ?? '').trim() ||
    accountHolderName !== (payout?.accountHolderName ?? '').trim()

  const hasChanges =
    !configured ||
    detailsChanged ||
    replaceAccountNumber

  const canSave =
    Boolean(bankName) &&
    accountHolderValid &&
    accountIsValid &&
    hasChanges &&
    bankName.length <= 100 &&
    accountHolderName.length <= 150

  // Convert the API mask to aligned masking dots for display only.
  // The original masked value is never sent back as an account number.
  const savedAccountDisplay = String(
    payout?.maskedAccountNumber || '',
  ).replace(/\*/g, '•')

  const handleSubmit = (event) => {
    event.preventDefault()

    if (!canSave || loading) return

    const payload = {
      bankName,
      accountHolderName,
      ...(accountNumberRequired
        ? { accountNumber: normalizeAccountNumber(form.accountNumber) }
        : {}),
    }

    onSave(payload)
  }

  const toggleReplacement = () => {
    if (loading) return

    setReplaceAccountNumber((current) => !current)

    setForm((current) => ({
      ...current,
      accountNumber: '',
    }))
  }

  return (
    <form className={styles.form} onSubmit={handleSubmit}>
      <h3>Bank account details</h3>

      <p className={styles.helper}>
        Manage the bank account used to receive your payouts.
      </p>

      {configured && (
        <div className={styles.info}>
          Your bank account is saved securely. You can edit the bank
          name or account holder name below. To use a different
          account number, select <strong>Change account number</strong>.
        </div>
      )}

      <Input
        label="Bank name"
        required
        maxLength={100}
        value={form.bankName}
        onChange={(event) => change('bankName', event.target.value)}
        disabled={loading}
        placeholder="e.g. Commercial Bank"
      />

      <Input
        label="Account holder name"
        required
        maxLength={150}
        value={form.accountHolderName}
        onChange={handleAccountHolderChange}
        disabled={loading}
        placeholder="Enter the account holder's name"
        helperText="Letters and spaces only."
        error={
          form.accountHolderName.trim() &&
          !accountHolderValid
            ? 'Use letters and spaces only.'
            : undefined
        }
      />

      {configured && !replaceAccountNumber && (
        <>
          <Input
            label="Saved account number"
            type="text"
            value={savedAccountDisplay || 'Account configured'}
            readOnly
            aria-readonly="true"
            autoComplete="off"
            helperText="Your account number is hidden for security. It will stay the same unless you change it."
            style={{
              fontFamily:
                'Consolas, Menlo, Monaco, monospace',
              fontVariantNumeric: 'tabular-nums',
              letterSpacing: '0.06em',
              fontWeight: 600,
            }}
          />

          <div>
            <Button
              variant="outline"
              type="button"
              onClick={toggleReplacement}
              disabled={loading}
            >
              Change account number
            </Button>
          </div>
        </>
      )}

      {accountNumberRequired && (
        <>
          <Input
            label={
              configured
                ? 'New account number'
                : 'Account number'
            }
            required
            type="text"
            inputMode="numeric"
            value={form.accountNumber}
            onChange={handleAccountNumberChange}
            disabled={loading}
            autoComplete="off"
            placeholder="Enter account number"
            helperText="Enter 6 to 34 digits. Spaces and hyphens are allowed for formatting. Leading zeros are preserved."
            error={
              form.accountNumber.length > 0 && accountNumberError
                ? accountNumberError
                : undefined
            }
          />

          {configured && (
            <div>
              <Button
                variant="outline"
                type="button"
                onClick={toggleReplacement}
                disabled={loading}
              >
                Keep saved account number
              </Button>
            </div>
          )}
        </>
      )}

      {configured && !hasChanges && (
        <p className={styles.helper}>
          Make a change to enable Save changes.
        </p>
      )}

      {error && (
        <InlineMessage variant="error">{error}</InlineMessage>
      )}

      <Footer
        cancel={onCancel}
        loading={loading}
        disabled={!canSave}
      />
    </form>
  )
}

function ActivityEditor({
  activity,
  verification,
  loading,
  error,
  onCancel,
  onProceed,
}) {
  const current = activity?.activityStatus || 'ACTIVE'

  const [next, setNext] = useState(
    current === 'PAUSED' ? 'ACTIVE' : 'PAUSED',
  )

  const eligible = verification?.status === 'APPROVED'

  return (
    <div className={styles.form}>
      <div className={styles.currentStatus}>
        Current status
        <span
          className={
            current === 'PAUSED'
              ? styles.paused
              : styles.active
          }
        >
          {current}
        </span>
      </div>

      <div className={styles.activityOptions}>
        <Radio
          name="provider-next-activity"
          value="PAUSED"
          label="Pause profile"
          helperText="Temporarily stop receiving new booking requests. Existing confirmed bookings continue."
          checked={next === 'PAUSED'}
          disabled={loading}
          onChange={() => setNext('PAUSED')}
        />

        <Radio
          name="provider-next-activity"
          value="ACTIVE"
          label="Reactivate profile"
          helperText="Allow new booking requests again when your verification is approved."
          checked={next === 'ACTIVE'}
          disabled={loading}
          onChange={() => setNext('ACTIVE')}
        />
      </div>

      <div className={styles.info}>
        Existing confirmed bookings remain unaffected by voluntary
        pause or reactivation.
      </div>

      {!eligible && (
        <InlineMessage variant="warning">
          Your verification must be approved before you can change
          your profile activity.
        </InlineMessage>
      )}

      {error && (
        <InlineMessage variant="error">{error}</InlineMessage>
      )}

      <div className={styles.footer}>
        <Button
          variant="outline"
          onClick={onCancel}
          disabled={loading}
        >
          Cancel
        </Button>

        <Button
          onClick={() => onProceed(next)}
          disabled={loading || !eligible || next === current}
        >
          Continue
        </Button>
      </div>
    </div>
  )
}

export default function ProviderManagementDialogs({
  open,
  setOpen,
  profile,
  activity,
  payout,
  verification,
  categories,
  provinces,
  onProfileUpdated,
  onActivityUpdated,
  onPayoutUpdated,
}) {
  const toast = useToast()
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')
  const [confirm, setConfirm] = useState(null)

  const close = () => {
    if (!loading) {
      setOpen(null)
      setConfirm(null)
      setError('')
    }
  }

  function closeAfterSuccess() {
    setOpen(null)
    setConfirm(null)
    setError('')
  }

  async function saveServices(payload) {
    setLoading(true)
    setError('')

    try {
      const updatedProfile = await updateProviderProfile(payload)
      await onProfileUpdated(updatedProfile)
      toast.success('Service information updated.')
      closeAfterSuccess()
    } catch (err) {
      setError(err.message || 'Unable to update services.')
    } finally {
      setLoading(false)
    }
  }

  async function savePayout(payload) {
    setLoading(true)
    setError('')

    try {
      const updated = await updateMyProviderPayoutDetails(payload)
      onPayoutUpdated(updated)
      toast.success('Payout details updated securely.')
      closeAfterSuccess()
    } catch (err) {
      setError(err.message || 'Unable to update payout details.')
    } finally {
      setLoading(false)
    }
  }

  async function changeActivity() {
    if (!confirm) return

    setLoading(true)
    setError('')

    try {
      const updated = confirm === 'PAUSED'
        ? await pauseMyProviderProfile()
        : await reactivateMyProviderProfile()

      onActivityUpdated(updated)

      toast.success(
        confirm === 'PAUSED'
          ? 'Your provider profile is paused.'
          : 'Your provider profile is active again.',
      )

      closeAfterSuccess()
    } catch (err) {
      setError(
        err.message || 'Unable to change your profile status.',
      )
    } finally {
      setLoading(false)
    }
  }

  return (
    <>
      <Modal
        isOpen={open === 'services'}
        onClose={close}
        closeOnBackdrop={!loading}
        className={styles.modal}
        title="Manage services"
      >
        {open === 'services' && (
          <ServicesEditor
            profile={profile}
            categories={categories}
            provinces={provinces}
            loading={loading}
            error={error}
            onSave={saveServices}
            onCancel={close}
          />
        )}
      </Modal>

      <Modal
        isOpen={open === 'payout'}
        onClose={close}
        closeOnBackdrop={!loading}
        className={styles.modal}
        title="Manage payout details"
      >
        {open === 'payout' && (
          <PayoutEditor
            payout={payout}
            loading={loading}
            error={error}
            onSave={savePayout}
            onCancel={close}
          />
        )}
      </Modal>

      <Modal
        isOpen={open === 'activity' && !confirm}
        onClose={close}
        closeOnBackdrop={!loading}
        className={styles.modal}
        title="Manage profile status"
      >
        {open === 'activity' && !confirm && (
          <ActivityEditor
            activity={activity}
            verification={verification}
            loading={loading}
            error={error}
            onCancel={close}
            onProceed={(next) => {
              setError('')
              setConfirm(next)
            }}
          />
        )}
      </Modal>

      <Modal
        isOpen={open === 'activity' && Boolean(confirm)}
        onClose={() => {
          if (!loading) setConfirm(null)
        }}
        closeOnBackdrop={!loading}
        className={styles.confirmModal}
        title={
          confirm === 'PAUSED'
            ? 'Pause your profile?'
            : 'Reactivate your profile?'
        }
      >
        {confirm && (
          <div className={styles.confirmBody}>
            <span
              className={
                confirm === 'PAUSED'
                  ? styles.warningIcon
                  : styles.successIcon
              }
            >
              {confirm === 'PAUSED' ? (
                <ProviderFeatureIcon name="alert" size={27} />
              ) : (
                <svg
                  width="27"
                  height="27"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  strokeWidth="2.2"
                  strokeLinecap="round"
                  strokeLinejoin="round"
                  aria-hidden="true"
                  focusable="false"
                >
                  <path d="M20 10a8 8 0 0 0-14-4.8L4 7" />
                  <path d="M4 3v4h4" />
                  <path d="M4 14a8 8 0 0 0 14 4.8l2-2" />
                  <path d="M16 17h4v4" />
                </svg>
              )}
            </span>

            <p>
              {confirm === 'PAUSED'
                ? 'Your profile will temporarily stop receiving new booking requests.'
                : 'Your profile can receive new booking requests again, provided your verification is approved.'}
            </p>

            <div className={styles.info}>
              Existing confirmed bookings will continue normally.
            </div>

            {error && (
              <InlineMessage variant="error">
                {error}
              </InlineMessage>
            )}

            <div className={styles.footer}>
              <Button
                variant="outline"
                disabled={loading}
                onClick={() => setConfirm(null)}
              >
                Back
              </Button>

              <Button
                disabled={loading}
                loading={loading}
                onClick={changeActivity}
              >
                {confirm === 'PAUSED'
                  ? 'Pause profile'
                  : 'Reactivate profile'}
              </Button>
            </div>
          </div>
        )}
      </Modal>
    </>
  )
}

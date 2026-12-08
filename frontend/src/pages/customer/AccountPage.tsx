import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { api, json } from '../../api'
import type { Address, Profile } from '../../types'
import { Field, Notice } from '../../ui'

function AddressForm({ onSuccess, initial }: { onSuccess: () => void; initial?: Address }) {
  const { t } = useTranslation()
  const mutation = useMutation({
    mutationFn: (form: FormData) =>
      api(
        `/api/me/addresses${initial ? `/${initial.id}` : ''}`,
        json(
          initial ? 'PUT' : 'POST',
          Object.fromEntries(
            [...form.entries()].map(([key, value]) => [
              key,
              key === 'defaultAddress' ? true : value,
            ]),
          ),
        ),
      ),
    onSuccess,
  })
  return (
    <form
      className="form-grid"
      onSubmit={(e) => {
        e.preventDefault()
        mutation.mutate(new FormData(e.currentTarget))
      }}
    >
      {(['recipient', 'phone', 'province', 'district', 'ward', 'line1'] as const).map((key) => (
        <Field key={key} label={t(key)}>
          <input
            name={key}
            defaultValue={initial?.[key]}
            required
            maxLength={key === 'phone' ? 20 : 200}
            type={key === 'phone' ? 'tel' : 'text'}
          />
        </Field>
      ))}
      <label className="check">
        <input type="checkbox" name="defaultAddress" defaultChecked={initial?.defaultAddress} />
        {t('defaultAddress')}
      </label>
      <Notice error={mutation.error} />
      <button className="button" disabled={mutation.isPending}>
        {t('save')}
      </button>
    </form>
  )
}

export function AccountPage() {
  const { t } = useTranslation()
  const client = useQueryClient()
  const [edit, setEdit] = useState<Address | null | undefined>(undefined)
  const profile = useQuery({ queryKey: ['profile'], queryFn: () => api<Profile>('/api/me') })
  const addresses = useQuery({
    queryKey: ['addresses'],
    queryFn: () => api<Address[]>('/api/me/addresses'),
  })
  const save = useMutation({
    mutationFn: (form: FormData) => api('/api/me', json('PUT', Object.fromEntries(form))),
    onSuccess: () => client.invalidateQueries({ queryKey: ['profile'] }),
  })
  const remove = useMutation({
    mutationFn: (id: number) => api(`/api/me/addresses/${id}`, json('DELETE')),
    onSuccess: () => client.invalidateQueries({ queryKey: ['addresses'] }),
  })
  function saved() {
    setEdit(undefined)
    void client.invalidateQueries({ queryKey: ['addresses'] })
  }
  return (
    <section className="section narrow">
      <h1>{t('account')}</h1>
      <Notice error={profile.error || addresses.error || remove.error} />
      <div className="panel">
        <h2>{t('profile')}</h2>
        {profile.data && (
          <form
            className="form-grid"
            onSubmit={(e) => {
              e.preventDefault()
              save.mutate(new FormData(e.currentTarget))
            }}
          >
            <Field label={t('displayName')}>
              <input
                name="displayName"
                defaultValue={profile.data.displayName}
                required
                maxLength={120}
              />
            </Field>
            <Field label={t('phone')}>
              <input name="phone" defaultValue={profile.data.phone} maxLength={20} />
            </Field>
            <p>{profile.data.email}</p>
            <Notice error={save.error} />
            <button className="button" disabled={save.isPending}>
              {t('save')}
            </button>
            {save.isSuccess && <span role="status">{t('saved')}</span>}
          </form>
        )}
      </div>
      <div className="panel">
        <div className="section-title">
          <h2>{t('addresses')}</h2>
          <button className="button secondary" onClick={() => setEdit(null)}>
            {t('newAddress')}
          </button>
        </div>
        {addresses.data?.map((a) => (
          <div className="address-row" key={a.id}>
            <p>
              <strong>{a.recipient}</strong> · {a.phone}
              <br />
              {a.line1}, {a.ward}, {a.district}, {a.province}
              {a.defaultAddress && <small>{t('defaultAddress')}</small>}
            </p>
            <div>
              <button className="text-button" onClick={() => setEdit(a)}>
                {t('edit')}
              </button>
              <button
                className="text-button"
                disabled={remove.isPending}
                onClick={() => remove.mutate(a.id)}
              >
                {t('remove')}
              </button>
            </div>
          </div>
        ))}
        {edit !== undefined && (
          <AddressForm key={edit?.id ?? 'new'} initial={edit ?? undefined} onSuccess={saved} />
        )}
      </div>
    </section>
  )
}

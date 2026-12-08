import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { api, json } from '../../api'
import type { Category } from '../../types'
import { Field, Loading, Notice } from '../../ui'

export function AdminCategoriesPage() {
  const { t } = useTranslation()
  const client = useQueryClient()
  const categories = useQuery({
    queryKey: ['admin-categories'],
    queryFn: () => api<Category[]>('/api/admin/categories'),
  })
  const english = useQuery({
    queryKey: ['admin-categories', 'en'],
    queryFn: () => api<Category[]>('/api/admin/categories?lang=en'),
  })
  const mutation = useMutation({
    mutationFn: (f: FormData) =>
      api(
        `/api/admin/categories${f.get('id') ? `/${f.get('id')}` : ''}`,
        json(f.get('id') ? 'PUT' : 'POST', {
          slug: f.get('slug'),
          nameVi: f.get('nameVi'),
          nameEn: f.get('nameEn'),
          active: f.has('active'),
        }),
      ),
    onSuccess: () => client.invalidateQueries({ queryKey: ['admin-categories'] }),
  })
  if (categories.isPending || english.isPending) return <Loading />
  if (categories.error || english.error) return <Notice error={categories.error || english.error} />
  return (
    <section className="section narrow">
      <h1>{t('categories')}</h1>
      <Notice error={categories.error || mutation.error} />
      {[...(categories.data ?? []), null].map((c) => (
        <form
          className="panel form-grid"
          key={c?.id ?? 'new'}
          onSubmit={(e) => {
            e.preventDefault()
            mutation.mutate(new FormData(e.currentTarget))
          }}
        >
          {c && <input type="hidden" name="id" value={c.id} />}
          <Field label={t('categorySlug')}>
            <input
              name="slug"
              defaultValue={c?.slug}
              required
              maxLength={100}
              pattern="[a-z0-9]+(-[a-z0-9]+)*"
            />
          </Field>
          <Field label={t('vi')}>
            <input name="nameVi" defaultValue={c?.name} required maxLength={120} />
          </Field>
          <Field label={t('en')}>
            <input
              name="nameEn"
              maxLength={120}
              defaultValue={c ? english.data?.find((value) => value.id === c.id)?.name : ''}
            />
          </Field>
          <label className="check">
            <input type="checkbox" name="active" defaultChecked={c?.active ?? true} />
            {t('active')}
          </label>
          <button className="button" disabled={mutation.isPending}>
            {t('save')}
          </button>
        </form>
      ))}
    </section>
  )
}

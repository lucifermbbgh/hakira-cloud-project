import { expect } from '@playwright/test'
import type { Page } from '@playwright/test'

export async function openQuantMenu(page: Page): Promise<void> {
  const catalog = page.getByRole('menuitem', { name: '行业与指标目录', exact: true })
  if (!(await catalog.isVisible())) await page.getByText('量化研究', { exact: true }).click()
  await expect(catalog).toBeVisible()
}

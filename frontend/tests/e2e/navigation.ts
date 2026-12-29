import { expect } from '@playwright/test'
import type { Page } from '@playwright/test'

export async function openQuantMenu(page: Page): Promise<void> {
  const catalog = page.getByRole('menuitem', { name: '标的与行业', exact: true })
  if (!(await catalog.isVisible())) await page.getByText('量化研究', { exact: true }).click()
  await expect(catalog).toBeVisible()
}

import { expect, type Page } from '@playwright/test';

export async function signInToDemo(page: Page) {
  await page.goto('/login');
  await page.getByRole('button', { name: /demo/i }).first().click();
  // A sleeping free server needs about a minute.
  await expect(page.getByRole('link', { name: 'Calendar', exact: true })).toBeVisible({
    timeout: 80_000,
  });
}

/** Opens the dialog of a next step, submits it and waits until it is gone. */
export async function step(page: Page, open: string, submit: string) {
  await page.getByLabel('Next step').getByRole('button', { name: open, exact: true }).click();
  const dialog = page.getByRole('dialog');
  for (const box of await dialog.getByRole('checkbox').all()) await box.check();
  await dialog.getByRole('button', { name: submit, exact: true }).click();
  await expect(dialog).toBeHidden();
}

export function dateFromToday(days: number): string {
  const day = new Date(Date.now() + days * 86_400_000);
  return day.toLocaleDateString('en-CA', { timeZone: 'Asia/Kolkata' });
}

/** The smallest valid PNG, one transparent pixel. */
export const PHOTO = {
  name: 'scratch.png',
  mimeType: 'image/png',
  buffer: Buffer.from(
    'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==',
    'base64',
  ),
};

import { expect, test } from '@playwright/test';
import { dateFromToday, PHOTO, signInToDemo } from './helpers.js';

test('a late return with damage is charged against the deposit', async ({ page }) => {
  await signInToDemo(page);
  await page.goto('/reports/overdue');
  await page.getByRole('link', { name: 'Take back' }).first().click();
  await expect(page.locator('.notice-warn')).toContainText(/late\. The fee is/);
  await page.getByRole('button', { name: 'Take back all items' }).click();

  await page.getByRole('button', { name: 'Record damage' }).click();
  await page.getByLabel('Charge', { exact: true }).fill('100');
  await page.getByLabel('What happened').fill('Scratch on the side');
  await page.locator('input[type=file]').setInputFiles(PHOTO);
  await expect(page.getByAltText('Added, number 1')).toBeVisible();
  await page.getByRole('button', { name: 'Save damage' }).click();
  await expect(page.getByText('Scratch on the side')).toBeVisible();
  await expect(page.locator('.settle-line')).toContainText('Keep');

  await page.getByRole('button', { name: 'Settle and close' }).click();
  await expect(page.getByText('Closed').first()).toBeVisible();
});

test('a visitor asks for a booking and the shop sees the quote', async ({ page, browser }) => {
  const visitor = `Visitor ${Date.now().toString(36)}`;
  await page.goto('/s/demo-rentals');
  await page.getByLabel('From').fill(dateFromToday(30), { timeout: 80_000 });
  await page.getByLabel('Until, that day included').fill(dateFromToday(31));
  await page.getByRole('button', { name: /^Add / }).first().click();
  const form = page.getByRole('form', { name: 'Booking request' });
  await form.getByLabel('Your name').fill(visitor);
  await form.getByLabel('Phone').fill(`98${String(Date.now()).slice(-8)}`);
  await form.getByRole('button', { name: 'Send the request' }).click();
  await expect(page.getByText('Nothing is reserved until then.')).toBeVisible();

  const staff = await (await browser.newContext()).newPage();
  await signInToDemo(staff);
  await staff.getByRole('link', { name: 'Bookings', exact: true }).click();
  const row = staff.getByRole('row').filter({ hasText: visitor });
  await expect(row).toContainText('Quote');
});

test('a page of the shop asks a stranger to sign in', async ({ page }) => {
  await page.goto('/bookings');
  await expect(page).toHaveURL(/\/login/);
});

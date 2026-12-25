import { expect, test } from '@playwright/test';
import { dateFromToday, step } from './helpers.js';

test('a new shop signs up and completes its first rental', async ({ page }) => {
  const tag = Date.now().toString(36);
  await page.goto('/signup');
  await page.getByLabel('Shop name').fill(`Harbour Rentals ${tag}`);
  await page.getByLabel('Your name').fill('Test Owner');
  await page.getByLabel('Email').fill(`owner-${tag}@example.com`);
  await page.getByLabel('Password').fill('a-long-test-password');
  await page.getByRole('button', { name: 'Open the shop' }).click();

  await test.step('add a tracked and a counted item', async () => {
    await page.getByRole('link', { name: 'Catalogue', exact: true }).click();
    await page
      .getByRole('button', { name: /add .*item/i })
      .first()
      .click();
    let dialog = page.getByRole('dialog');
    await dialog.getByText('Counted stock').click();
    await dialog.getByLabel('Name').fill('Garden chair');
    await dialog.getByLabel('Rate per day').fill('20');
    await dialog.getByLabel('Deposit each').fill('50');
    await dialog.getByLabel('How many you own').fill('60');
    await dialog.getByRole('button', { name: 'Add item' }).click();
    await expect(dialog).toBeHidden();

    await page.getByRole('link', { name: 'Catalogue', exact: true }).click();
    await page
      .getByRole('button', { name: /add .*item/i })
      .first()
      .click();
    dialog = page.getByRole('dialog');
    await dialog.getByLabel('Name').fill('Projector');
    await dialog.getByLabel('Rate per day').fill('900');
    await dialog.getByLabel('Deposit each').fill('5000');
    await dialog.getByRole('button', { name: 'Add item' }).click();
    await expect(page.getByRole('heading', { level: 1, name: /Projector/ })).toBeVisible();
    await page.getByRole('button', { name: 'Add a unit' }).first().click();
    dialog = page.getByRole('dialog');
    await dialog.getByLabel('Tag').fill('PRO-01');
    await dialog
      .getByRole('button', { name: /add|save/i })
      .last()
      .click();
    await expect(page.getByRole('cell', { name: 'PRO-01' })).toBeVisible();
  });

  await test.step('turn a pasted message into a quote', async () => {
    await page.goto('/enquiries/new');
    await page
      .getByLabel('Message from the customer')
      .fill(
        `Hello, I need 30 garden chairs and 1 projector from ${dateFromToday(1)} to ${dateFromToday(3)}. Asha Nair, 9800011122`,
      );
    await page.getByRole('button', { name: 'Read the message' }).click();
    await expect(page.getByText('What the customer wrote')).toBeVisible();
    const sheet = page.getByRole('form', { name: 'Quote' });
    await expect(sheet.getByLabel('Quantity of Garden chair')).toHaveValue('30');
    await expect(sheet.getByLabel('Quantity of Projector')).toHaveValue('1');
    // Lines that the reading is unsure about wait for a person.
    for (const confirm of await sheet.getByRole('button', { name: /^Yes, / }).all()) {
      await confirm.click();
    }
    // The built in rules leave the name to a person.
    await sheet.getByLabel('Name', { exact: true }).fill('Asha Nair');
    await sheet.getByRole('button', { name: 'Create quote' }).click();
    await expect(page).toHaveURL(/\/bookings\/[0-9a-f-]{36}$/);
  });

  await test.step('hold, confirm and hand over', async () => {
    await page.getByRole('button', { name: 'Customer accepts' }).click();
    await step(page, 'Record advance', 'Record and confirm');
    await step(page, 'Take deposit', 'Record payment');
    await step(page, 'Record balance', 'Record payment');
    await step(page, 'Hand over', 'Hand over');
  });

  await test.step('take back, charge damage and settle', async () => {
    await page.getByRole('link', { name: 'Take back' }).click();
    await page.getByRole('button', { name: 'Take back all items' }).click();
    await page.getByRole('button', { name: 'Record damage' }).click();
    await page.getByLabel('What is damaged').selectOption({ label: 'Projector PRO-01' });
    await page.getByLabel('Charge', { exact: true }).fill('750');
    await page.getByLabel('What happened').fill('Lens cap missing');
    await page.getByRole('button', { name: 'Save damage' }).click();
    // Deposits of 30 x 50 and 5000, less the damage.
    await expect(page.locator('.settle-line')).toContainText('5,750');
    await page.getByRole('button', { name: 'Settle and close' }).click();
    await expect(page.getByText('Closed').first()).toBeVisible();
  });

  await test.step('see the rental in the reports', async () => {
    await page.getByRole('link', { name: 'Reports', exact: true }).click();
    await page
      .getByRole('navigation', { name: 'Reports' })
      .getByRole('link', { name: /revenue|money/i })
      .click();
    await expect(page.getByRole('table')).toContainText(/\d/);
  });
});

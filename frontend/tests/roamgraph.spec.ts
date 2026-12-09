import { expect, test } from "@playwright/test";

async function selectPointRoute(
  page: import("@playwright/test").Page,
  origin: string,
  destination: string,
) {
  const selects = page.locator("aside select");
  await selects.nth(0).selectOption(origin);
  await selects.nth(1).selectOption(destination);
}

test("loads locations and provider catalog", async ({ page }) => {
  await page.goto("/");

  await expect(page.getByRole("heading", { name: "RoamGraph" })).toBeVisible();
  await expect(page.getByText("Dados demonstrativos")).toBeVisible();
  await expect(page.locator("aside select").first()).toContainText("Wroclaw");
});

test("filters Wroclaw to Prague by cheapest bus", async ({ page }) => {
  await page.goto("/");
  await selectPointRoute(page, "wroclaw", "prague");

  const selects = page.locator("aside select");
  await selects.nth(2).selectOption("BUS");
  await selects.nth(3).selectOption("CHEAPEST");
  await page.getByRole("button", { name: "Otimizar rotas" }).click();

  await expect(page.getByText("R$ 75.00").first()).toBeVisible({ timeout: 10_000 });
  await expect(page.getByText("wroclaw → prague", { exact: false }).first()).toBeVisible();
});

test("sends refresh=true when external price refresh is enabled", async ({ page }) => {
  await page.goto("/");
  await selectPointRoute(page, "berlin", "madrid");

  const refreshCheckbox = page.getByTitle("Ignora o cache de offers Amadeus nesta busca");
  await refreshCheckbox.check();

  const requestPromise = page.waitForRequest((request) =>
    request.url().includes("/api/search") && request.url().includes("refresh=true")
  );
  await page.getByRole("button", { name: "Otimizar rotas" }).click();

  const request = await requestPromise;
  expect(new URL(request.url()).searchParams.get("refresh")).toBe("true");
});

test("shows an explicit message when bus-only Berlin Madrid has no route", async ({ page }) => {
  await page.goto("/");
  await selectPointRoute(page, "berlin", "madrid");

  const selects = page.locator("aside select");
  await selects.nth(2).selectOption("BUS");
  await selects.nth(3).selectOption("CHEAPEST");
  await page.getByRole("button", { name: "Otimizar rotas" }).click();

  await expect(page.getByText("Nenhuma rota encontrada com estes filtros e datas.", { exact: false }))
    .toBeVisible({ timeout: 10_000 });
});

export async function pauseBrowserClock(page) {
  const time = await page.evaluate(() => Date.now());
  // Hold wall time while the pause command crosses into the browser.
  await page.clock.setFixedTime(time);
  await page.clock.pauseAt(time);
  await page.clock.setSystemTime(time);
}

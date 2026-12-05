export async function addPreparationStyles(page, baseUrl) {
  // Keep layout checks independent of the public font service, as in the hosted journeys.
  if (!process.env.FFB_VISUAL_FONTS) await page.route('https://fonts.googleapis.com/**', route =>
    route.fulfill({ contentType: 'text/css', body: '' }));
  for (const style of ['site.css', 'teambuilder.css', 'builder-layout.css'])
    await page.addStyleTag({ url: `${baseUrl}/assets/${style}` });
}

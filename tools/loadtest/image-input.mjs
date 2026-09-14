// Keep selection pure so the same order can be checked without k6 or credentials.
export function parseImages(single, multiple) {
  if (single !== undefined && multiple !== undefined) throw new Error('Set only LOAD_TEST_IMAGE or LOAD_TEST_IMAGES');
  const paths = multiple === undefined ? [single] : JSON.parse(multiple);
  if (!Array.isArray(paths) || paths.length < 1 || paths.length > 64) throw new Error('Provide 1 to 64 image paths');
  const seen = new Set();
  return paths.map(path => {
    if (typeof path !== 'string' || !path.trim() || /[\r\n\0]/.test(path) || /^[a-z]+:\/\//i.test(path)) {
      throw new Error('Image paths must be local files');
    }
    const normalized = path.replace(/\\/g, '/');
    if (seen.has(normalized)) throw new Error('Duplicate image path');
    seen.add(normalized);
    const name = normalized.split('/').pop();
    const extension = name.split('.').pop().toLowerCase();
    if (!['jpg', 'jpeg', 'png'].includes(extension)) throw new Error('Only JPEG and PNG images are supported');
    return { path, name, contentType: extension === 'png' ? 'image/png' : 'image/jpeg' };
  });
}

export function imageForRequest(images, sequence) {
  if (!images.length || !Number.isSafeInteger(sequence) || sequence < 0) throw new Error('Invalid image sequence');
  return { ...images[sequence % images.length], index: sequence % images.length + 1 };
}

import { useRef, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Alert, Box, Button, Chip, Dialog, DialogActions, DialogContent, DialogContentText, DialogTitle, FormControlLabel, LinearProgress, Paper, Radio, RadioGroup, Stack, TextField, Typography,
} from '@mui/material';
import { ArrowBack, ArrowForward, CloudUploadOutlined } from '@mui/icons-material';
import { staffProductsApi, type PhotoView } from '@/api/staffProducts';
import { friendlyError } from './friendlyError';
import { prepareImage } from './prepareImage';

const MAX_PHOTOS = 8;
type Scope = 'FAMILY' | 'VARIANT';
interface Upload { key: number; name: string; state: 'working' | 'done' | 'failed'; message?: string }

/** Moves one photo to the place of another and returns the new order (ids). */
export const reordered = (ids: string[], moving: string, before: string): string[] => {
  if (moving === before) return ids;
  const without = ids.filter((id) => id !== moving);
  const at = without.indexOf(before);
  return [...without.slice(0, at), moving, ...without.slice(at)];
};

/**
 * Step 3: the photos. Drop or choose files; JPEG and PNG go straight up, WebP/HEIC and the like are converted to JPEG in the browser first.
 * Drag a photo (or use the arrows) to change the order, choose the main photo, describe each photo for people who cannot see it, and remove it.
 * Photos are shared by every size/weight/colour of the product unless one version is given its own.
 */
const PhotosStep = ({ productId }: { productId: string }) => {
  const queryClient = useQueryClient();
  const input = useRef<HTMLInputElement>(null);
  const [scope, setScope] = useState<Scope>('FAMILY');
  const [uploads, setUploads] = useState<Upload[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [dragging, setDragging] = useState<string | null>(null);
  const [over, setOver] = useState(false);
  const [toRemove, setToRemove] = useState<PhotoView | null>(null);

  const photos = useQuery({ queryKey: ['staff-product-photos', productId], queryFn: () => staffProductsApi.photos(productId) });
  const variants = useQuery({ queryKey: ['staff-product-variants', productId], queryFn: () => staffProductsApi.variants(productId) });
  const here = variants.data?.find((v) => v.productId === productId);
  const hasVersions = (variants.data?.length ?? 0) > 1;
  const list = (scope === 'FAMILY' ? photos.data?.shared : photos.data?.own) ?? [];
  const refresh = () => {
    void queryClient.invalidateQueries({ queryKey: ['staff-product-photos'] });
    void queryClient.invalidateQueries({ queryKey: ['staff-product', productId] });
    void queryClient.invalidateQueries({ queryKey: ['staff-products'] });
  };

  const upload = async (files: File[]) => {
    setError(null);
    let room = MAX_PHOTOS - list.length;
    if (files.length > room) setError(`A product can have at most ${MAX_PHOTOS} photos. ${room > 0 ? `Only the first ${room} will be added.` : 'Remove one before adding another.'}`);
    for (const file of files.slice(0, Math.max(room, 0))) {
      const key = Date.now() + Math.random();
      setUploads((u) => [...u, { key, name: file.name, state: 'working' }]);
      const prepared = await prepareImage(file);
      if (!prepared.ok) {
        setUploads((u) => u.map((x) => (x.key === key ? { ...x, state: 'failed', message: prepared.message } : x)));
        continue;
      }
      try {
        await staffProductsApi.uploadPhoto(productId, prepared.file, scope);
        room -= 1;
        setUploads((u) => u.map((x) => (x.key === key ? { ...x, state: 'done', message: prepared.converted ? 'Converted to JPEG and added.' : 'Added.' } : x)));
      } catch (err) {
        setUploads((u) => u.map((x) => (x.key === key ? { ...x, state: 'failed', message: friendlyError(err, `"${file.name}" could not be uploaded. Please try again.`) } : x)));
      }
    }
    refresh();
  };

  const makeMain = useMutation({ mutationFn: (p: PhotoView) => staffProductsApi.updatePhoto(productId, p.id, { main: true }), onSuccess: refresh, onError: (e) => setError(friendlyError(e, 'The main photo could not be changed.')) });
  const describe = useMutation({ mutationFn: ({ p, text }: { p: PhotoView; text: string }) => staffProductsApi.updatePhoto(productId, p.id, { altText: text }), onSuccess: refresh, onError: (e) => setError(friendlyError(e, 'The description could not be saved.')) });
  const order = useMutation({ mutationFn: (ids: string[]) => staffProductsApi.orderPhotos(productId, scope, ids), onSuccess: refresh, onError: (e) => setError(friendlyError(e, 'The order could not be changed. Please reload and try again.')) });
  const remove = useMutation({
    mutationFn: (p: PhotoView) => staffProductsApi.removePhoto(productId, p.id),
    onSuccess: () => { setToRemove(null); refresh(); },
    onError: (e) => { setToRemove(null); setError(friendlyError(e, 'The photo could not be removed.')); },
  });

  const move = (p: PhotoView, delta: number) => {
    const ids = list.map((x) => x.id);
    const at = ids.indexOf(p.id);
    const to = at + delta;
    if (to < 0 || to >= ids.length) return;
    [ids[at], ids[to]] = [ids[to], ids[at]];
    order.mutate(ids);
  };

  return (
    <Box data-testid="photos-step">
      <Typography variant="h6" gutterBottom>Photos</Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
        Add up to {MAX_PHOTOS} clear photos. The first one is the main photo shown in the shop. JPEG and PNG photos up to 5 MB work best; other formats from your phone are converted for you.
      </Typography>

      {hasVersions && (
        <Paper variant="outlined" sx={{ p: 2, mb: 2 }}>
          <Typography variant="subtitle2" gutterBottom>These photos are for</Typography>
          <RadioGroup value={scope} onChange={(e) => setScope(e.target.value as Scope)} data-testid="photo-scope">
            <FormControlLabel value="FAMILY" control={<Radio />} label="All sizes, weights and colours of this product" />
            <FormControlLabel value="VARIANT" control={<Radio />} label={`Only ${here?.label ? `"${here.label}"` : 'this version'} (replaces the shared photos for it)`} />
          </RadioGroup>
          {scope === 'FAMILY' && (photos.data?.own.length ?? 0) > 0 && <Alert severity="info" sx={{ mt: 1 }}>This version has its own photos, so customers see those instead of the shared ones.</Alert>}
        </Paper>
      )}

      <Box
        role="button" tabIndex={0} aria-label="Add photos: drop files here or press Enter to choose" data-testid="drop-zone"
        onClick={() => input.current?.click()} onKeyDown={(e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); input.current?.click(); } }}
        onDragOver={(e) => { if (e.dataTransfer.types.includes('Files')) { e.preventDefault(); setOver(true); } }}
        onDragLeave={() => setOver(false)}
        onDrop={(e) => { if (e.dataTransfer.files.length > 0) { e.preventDefault(); setOver(false); void upload(Array.from(e.dataTransfer.files)); } }}
        sx={{ border: '2px dashed', borderColor: over ? 'primary.main' : 'divider', bgcolor: over ? 'action.hover' : 'transparent', borderRadius: 2, p: 4, textAlign: 'center', cursor: 'pointer', mb: 2 }}>
        <CloudUploadOutlined sx={{ fontSize: 40, color: 'text.secondary' }} />
        <Typography>Drop photos here, or <b>choose photos</b></Typography>
        <input ref={input} type="file" multiple hidden accept="image/*,.heic,.heif,.webp" data-testid="photo-input"
          onChange={(e) => { const files = Array.from(e.target.files ?? []); e.target.value = ''; if (files.length > 0) void upload(files); }} />
      </Box>

      {uploads.length > 0 && (
        <Stack spacing={0.5} sx={{ mb: 2 }} data-testid="upload-list" aria-live="polite">
          {uploads.map((u) => (
            <Box key={u.key}>
              <Typography variant="body2" color={u.state === 'failed' ? 'error' : 'text.secondary'}>{u.name}: {u.state === 'working' ? 'getting it ready…' : u.message}</Typography>
              {u.state === 'working' && <LinearProgress />}
            </Box>
          ))}
          <Button size="small" onClick={() => setUploads([])} sx={{ alignSelf: 'flex-start' }}>Clear this list</Button>
        </Stack>
      )}
      {error && <Alert severity="error" sx={{ mb: 2 }} onClose={() => setError(null)} data-testid="photos-error">{error}</Alert>}

      {list.length === 0 && photos.data && <Typography color="text.secondary" data-testid="no-photos">No photos yet. Products with photos sell better.</Typography>}
      <Box sx={{ display: 'grid', gridTemplateColumns: { xs: '1fr', sm: 'repeat(2, 1fr)', md: 'repeat(4, 1fr)' }, gap: 2 }} data-testid="photo-grid">
        {list.map((p, index) => (
          <Paper key={p.id} variant="outlined" data-testid="photo-card" draggable
            onDragStart={(e) => { setDragging(p.id); e.dataTransfer.effectAllowed = 'move'; }}
            onDragOver={(e) => { if (dragging) e.preventDefault(); }}
            onDrop={(e) => { if (dragging) { e.preventDefault(); order.mutate(reordered(list.map((x) => x.id), dragging, p.id)); setDragging(null); } }}
            onDragEnd={() => setDragging(null)}
            sx={{ p: 1, opacity: dragging === p.id ? 0.5 : 1 }}>
            <Box component="img" src={p.cardUrl} alt={p.altText ?? `Photo ${index + 1}`} sx={{ width: '100%', aspectRatio: '1 / 1', objectFit: 'contain', bgcolor: 'action.hover', borderRadius: 1 }} />
            <Stack direction="row" spacing={0.5} alignItems="center" sx={{ mt: 0.5 }}>
              {p.main ? <Chip size="small" color="primary" label="Main photo" data-testid="main-badge" /> : <Button size="small" onClick={() => makeMain.mutate(p)} data-testid="make-main">Make main</Button>}
              <Box sx={{ flexGrow: 1 }} />
              <Button size="small" aria-label={`Move photo ${index + 1} earlier`} disabled={index === 0 || order.isPending} onClick={() => move(p, -1)} sx={{ minWidth: 0 }}><ArrowBack fontSize="small" /></Button>
              <Button size="small" aria-label={`Move photo ${index + 1} later`} disabled={index === list.length - 1 || order.isPending} onClick={() => move(p, 1)} sx={{ minWidth: 0 }}><ArrowForward fontSize="small" /></Button>
            </Stack>
            <TextField size="small" fullWidth margin="dense" label="Describe this photo" defaultValue={p.altText ?? ''} inputProps={{ maxLength: 200 }}
              helperText="For people who cannot see it, for example: Front of the bat"
              onBlur={(e) => { if (e.target.value.trim() !== (p.altText ?? '')) describe.mutate({ p, text: e.target.value }); }} />
            <Button size="small" color="error" onClick={() => setToRemove(p)} data-testid="remove-photo">Remove</Button>
          </Paper>
        ))}
      </Box>

      <Dialog open={!!toRemove} onClose={() => setToRemove(null)}>
        <DialogTitle>Remove this photo?</DialogTitle>
        <DialogContent><DialogContentText>The photo is taken off the product and deleted.{toRemove?.main ? ' Another photo becomes the main photo.' : ''}</DialogContentText></DialogContent>
        <DialogActions>
          <Button onClick={() => setToRemove(null)}>Keep it</Button>
          <Button color="error" variant="contained" disabled={remove.isPending} onClick={() => toRemove && remove.mutate(toRemove)} data-testid="confirm-remove-photo">Remove</Button>
        </DialogActions>
      </Dialog>
    </Box>
  );
};

export default PhotosStep;

import { useQuery } from '@tanstack/react-query';
import { Box, Button, CircularProgress, Dialog, DialogActions, DialogContent, DialogTitle, Stack, Typography } from '@mui/material';
import { staffProductsApi, type AuditEntry } from '@/api/staffProducts';

const stamp = (iso: string) => new Date(iso).toLocaleString('en-GB', { dateStyle: 'medium', timeStyle: 'short' });

const TITLES: Record<string, string> = {
  CREATED: 'Product created', UPDATED: 'Details changed', PUBLISHED: 'Published to the shop', ARCHIVED: 'Archived (removed from the shop)',
  PRICE_CHANGED: 'Price changed', STARTING_STOCK_SET: 'Starting stock set', IMAGE_ADDED: 'Photo added', IMAGE_REMOVED: 'Photo removed',
  IMAGE_UPDATED: 'Photo details or order changed', PRIMARY_IMAGE_CHANGED: 'Main photo changed', ATTRIBUTES_CHANGED: 'Product facts changed',
  TAGS_CHANGED: 'Search words changed', VARIANT_SET: 'Size, weight or colour set',
};

const FIELDS: Record<string, string> = {
  name: 'Name', sku: 'SKU', slug: 'Web address', description: 'Description', brandId: 'Brand', categoryId: 'Category', sportId: 'Sport', status: 'Status',
  mrp: 'MRP', sellingPrice: 'Price', quantity: 'Starting stock', tags: 'Search words', variantLabel: 'Size, weight or colour', altText: 'Photo description',
};

const shown = (value: string | null) => (value === null || value === '' ? 'nothing' : value === 'ACTIVE' ? 'Published' : value);

/** One line per changed field, in plain words. Internal ids and technical fields are not shown. */
export const describeChanges = (entry: AuditEntry): string[] =>
  Object.entries(entry.changes)
    .filter(([field, change]) => FIELDS[field] && change.before !== change.after)
    .map(([field, change]) => (change.before === null ? `${FIELDS[field]}: ${shown(change.after)}` : `${FIELDS[field]}: ${shown(change.before)} → ${shown(change.after)}`));

/** Who changed what and when, from the audit log (newest first). */
const ProductHistoryDialog = ({ productId, name, onClose }: { productId: string | null; name: string; onClose: () => void }) => {
  const history = useQuery({ queryKey: ['staff-product-history', productId], queryFn: () => staffProductsApi.history(productId as string), enabled: !!productId });
  return (
    <Dialog open={!!productId} onClose={onClose} fullWidth maxWidth="sm" aria-labelledby="history-title">
      <DialogTitle id="history-title">History of {name}</DialogTitle>
      <DialogContent dividers>
        {history.isLoading && <CircularProgress size={24} aria-label="Loading history" />}
        {history.isError && <Typography color="error">We could not load the history. Please try again.</Typography>}
        {history.data?.length === 0 && <Typography color="text.secondary">Nothing has been recorded yet.</Typography>}
        <Stack spacing={1.5} data-testid="history-list">
          {history.data?.map((entry) => (
            <Box key={entry.id}>
              <Typography variant="body2" fontWeight={700}>{TITLES[entry.action] ?? 'Changed'}</Typography>
              {describeChanges(entry).map((line) => <Typography key={line} variant="body2" color="text.secondary">{line}</Typography>)}
              <Typography variant="caption" color="text.disabled">{stamp(entry.occurredAt)} · by {entry.actorId.slice(0, 8)}</Typography>
            </Box>
          ))}
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  );
};

export default ProductHistoryDialog;

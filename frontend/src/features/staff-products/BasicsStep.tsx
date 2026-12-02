import { useEffect, useMemo, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, Box, Button, CircularProgress, InputAdornment, MenuItem, Stack, TextField, Typography } from '@mui/material';
import { catalogApi } from '@/api/catalog';
import { staffProductsApi } from '@/api/staffProducts';
import { friendlyError } from './friendlyError';
import { buildPrefill, type SourcingFacts } from './sourcingPrefill';

interface Props {
  /** Absent while a new product is being started; present when editing. */
  productId?: string;
  onSaved: (productId: string) => void;
  /** Facts handed over by an approved sourcing proposal (a new product only). Names, brand, sport, category and specifications; never a price, photo or supplier. */
  sourcing?: SourcingFacts | null;
}

interface Form {
  name: string; description: string; sportId: string; categoryId: string; brandId: string;
  mrp: string; sellingPrice: string; startingStock: string; variantLabel: string; sku: string; tags: string;
}
const EMPTY: Form = { name: '', description: '', sportId: '', categoryId: '', brandId: '', mrp: '', sellingPrice: '', startingStock: '0', variantLabel: '', sku: '', tags: '' };

const num = (text: string) => (text.trim() === '' ? NaN : Number(text));
const splitTags = (text: string) => text.split(',').map((t) => t.trim()).filter(Boolean);

/** Step 1: what the product is and what it costs. Saves a DRAFT (invisible to customers) so nothing is lost between steps. */
const BasicsStep = ({ productId, onSaved, sourcing }: Props) => {
  const queryClient = useQueryClient();
  const editing = !!productId;
  const [form, setForm] = useState<Form>(EMPTY);
  const [touched, setTouched] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const sports = useQuery({ queryKey: ['sports'], queryFn: catalogApi.getSports });
  const categories = useQuery({ queryKey: ['categories'], queryFn: catalogApi.getCategories });
  const brands = useQuery({ queryKey: ['brands'], queryFn: catalogApi.getBrands });
  const product = useQuery({ queryKey: ['staff-product', productId], queryFn: () => staffProductsApi.get(productId as string), enabled: editing });
  const price = useQuery({ queryKey: ['staff-product-price', productId], queryFn: () => staffProductsApi.price(productId as string), enabled: editing, retry: false });
  const tags = useQuery({ queryKey: ['staff-product-tags', productId], queryFn: () => staffProductsApi.tags(productId as string), enabled: editing });
  const variants = useQuery({ queryKey: ['staff-product-variants', productId], queryFn: () => staffProductsApi.variants(productId as string), enabled: editing });

  // Fill the form once, when everything it needs has arrived.
  const [filled, setFilled] = useState(false);
  useEffect(() => {
    if (!editing || filled || !product.data || tags.data === undefined || variants.data === undefined) return;
    if (price.isLoading) return;
    setForm({
      name: product.data.name, description: product.data.description ?? '', sportId: product.data.sportId, categoryId: product.data.categoryId, brandId: product.data.brandId,
      mrp: price.data ? String(price.data.mrp) : '', sellingPrice: price.data ? String(price.data.sellingPrice) : '', startingStock: '0',
      variantLabel: variants.data.find((v) => v.productId === productId)?.label ?? '', sku: product.data.sku, tags: tags.data.join(', '),
    });
    setFilled(true);
  }, [editing, filled, product.data, price.data, price.isLoading, tags.data, variants.data, productId]);

  // A new product started from a sourcing proposal: fill in the facts once, as soon as the brand, sport and category lists are known.
  const [prefillNotes, setPrefillNotes] = useState<string[] | null>(null);
  useEffect(() => {
    if (editing || !sourcing || prefillNotes !== null || !sports.data || !categories.data || !brands.data) return;
    const p = buildPrefill(sourcing, { brands: brands.data, sports: sports.data, categories: categories.data });
    setForm((f) => ({ ...f, name: p.name, description: p.description, brandId: p.brandId, sportId: p.sportId, categoryId: p.categoryId }));
    setPrefillNotes(p.notes);
  }, [editing, sourcing, prefillNotes, sports.data, categories.data, brands.data]);

  const set = (key: keyof Form) => (e: React.ChangeEvent<HTMLInputElement>) => setForm((f) => ({ ...f, [key]: e.target.value }));

  const problems = useMemo(() => {
    const out: Partial<Record<keyof Form, string>> = {};
    if (!form.name.trim()) out.name = 'Give the product a name.';
    if (!form.sportId) out.sportId = 'Choose a sport.';
    if (!form.categoryId) out.categoryId = 'Choose a category.';
    if (!form.brandId) out.brandId = 'Choose a brand.';
    const selling = num(form.sellingPrice);
    const mrp = num(form.mrp);
    if (!(selling > 0)) out.sellingPrice = 'Enter the selling price (more than zero).';
    if (!(mrp > 0)) out.mrp = 'Enter the MRP, the printed maximum price.';
    else if (selling > 0 && mrp < selling) out.mrp = 'The MRP cannot be lower than the selling price.';
    if (!editing) {
      const stock = num(form.startingStock);
      if (!(Number.isInteger(stock) && stock >= 0 && stock <= 100000)) out.startingStock = 'Enter how many you have, from 0 to 100000.';
    }
    if (splitTags(form.tags).length > 15) out.tags = 'Use at most 15 search words.';
    return out;
  }, [form, editing]);

  const save = useMutation({
    mutationFn: async () => {
      const mrp = Number(form.mrp);
      const sellingPrice = Number(form.sellingPrice);
      const wanted = splitTags(form.tags);
      if (!editing) {
        const created = await staffProductsApi.createDraft({
          name: form.name.trim(), description: form.description.trim() || undefined, brandId: form.brandId, categoryId: form.categoryId, sportId: form.sportId,
          variantLabel: form.variantLabel.trim() || undefined, sku: form.sku.trim() || undefined, mrp, sellingPrice, startingStock: Number(form.startingStock),
        });
        if (wanted.length > 0) await staffProductsApi.replaceTags(created.product.id, wanted);
        return created.product.id;
      }
      const current = product.data!;
      await staffProductsApi.update(current.id, {
        sku: form.sku.trim() || current.sku, name: form.name.trim(), slug: current.slug, description: form.description.trim() || null,
        brandId: form.brandId, categoryId: form.categoryId, sportId: form.sportId,
        weight: current.weight, weightUnit: current.weightUnit, length: current.length, width: current.width, height: current.height, dimensionUnit: current.dimensionUnit,
      });
      if (!price.data || price.data.mrp !== mrp || price.data.sellingPrice !== sellingPrice) await staffProductsApi.changePrice(current.id, mrp, sellingPrice);
      if (JSON.stringify(splitTags(form.tags).map((t) => t.toLowerCase()).sort()) !== JSON.stringify([...(tags.data ?? [])].sort())) await staffProductsApi.replaceTags(current.id, wanted);
      return current.id;
    },
    onSuccess: (id) => {
      setError(null);
      void queryClient.invalidateQueries({ queryKey: ['staff-products'] });
      void queryClient.invalidateQueries({ queryKey: ['staff-product', id] });
      void queryClient.invalidateQueries({ queryKey: ['staff-product-price', id] });
      void queryClient.invalidateQueries({ queryKey: ['staff-product-tags', id] });
      void queryClient.invalidateQueries({ queryKey: ['staff-product-variants', id] });
      onSaved(id);
    },
    onError: (err) => setError(friendlyError(err, 'We could not save the product. Please check your details and try again.')),
  });

  if (editing && !filled) {
    return product.isError ? <Alert severity="error">We could not load this product.</Alert> : <CircularProgress aria-label="Loading product" />;
  }
  const show = (key: keyof Form) => (touched && problems[key] ? problems[key] : undefined);

  return (
    <Box component="form" noValidate onSubmit={(e) => { e.preventDefault(); setTouched(true); if (Object.keys(problems).length === 0) save.mutate(); }} data-testid="basics-step">
      {sourcing && !editing && (
        <Alert severity="info" sx={{ mb: 2 }} data-testid="sourcing-banner">
          Started from the approved sourcing proposal for "{sourcing.name}". Only product facts were copied: no price, stock, photos or supplier details. Please check everything and add the price and photos yourself.
          {prefillNotes?.map((n) => <Box key={n} component="span" sx={{ display: 'block', mt: 0.5 }}>{n}</Box>)}
        </Alert>
      )}
      <Typography variant="h6" gutterBottom>About the product</Typography>
      <Stack spacing={2}>
        <TextField label="Product name" required value={form.name} onChange={set('name')} error={!!show('name')} helperText={show('name') ?? 'For example: Kashmir Willow Cricket Bat'} inputProps={{ maxLength: 200 }} />
        <TextField label="Description" multiline minRows={3} value={form.description} onChange={set('description')} helperText="What makes it good, who it is for. Customers read this." inputProps={{ maxLength: 2000 }} />
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
          <TextField select fullWidth label="Sport" required value={form.sportId} onChange={set('sportId')} error={!!show('sportId')} helperText={show('sportId')}>
            {(sports.data ?? []).map((s) => <MenuItem key={s.id} value={s.id}>{s.name}</MenuItem>)}
          </TextField>
          <TextField select fullWidth label="Category" required value={form.categoryId} onChange={set('categoryId')} error={!!show('categoryId')} helperText={show('categoryId')}>
            {(categories.data ?? []).map((c) => <MenuItem key={c.id} value={c.id}>{c.name}</MenuItem>)}
          </TextField>
          <TextField select fullWidth label="Brand" required value={form.brandId} onChange={set('brandId')} error={!!show('brandId')} helperText={show('brandId')}>
            {(brands.data ?? []).map((b) => <MenuItem key={b.id} value={b.id}>{b.name}</MenuItem>)}
          </TextField>
        </Stack>

        <Typography variant="h6" sx={{ pt: 1 }}>Price and stock</Typography>
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
          <TextField label="Selling price" required value={form.sellingPrice} onChange={set('sellingPrice')} error={!!show('sellingPrice')} helperText={show('sellingPrice') ?? 'What the customer pays'}
            InputProps={{ startAdornment: <InputAdornment position="start">₹</InputAdornment> }} inputProps={{ inputMode: 'decimal' }} fullWidth />
          <TextField label="MRP" required value={form.mrp} onChange={set('mrp')} error={!!show('mrp')} helperText={show('mrp') ?? 'The printed maximum price'}
            InputProps={{ startAdornment: <InputAdornment position="start">₹</InputAdornment> }} inputProps={{ inputMode: 'decimal' }} fullWidth />
          <TextField label={editing ? 'Starting stock' : 'How many do you have?'} required={!editing} value={editing ? '' : form.startingStock} onChange={set('startingStock')} disabled={editing}
            error={!!show('startingStock')} helperText={editing ? 'Stock is changed by an administrator.' : show('startingStock') ?? 'You can only set this now'} inputProps={{ inputMode: 'numeric' }} fullWidth />
        </Stack>

        <Typography variant="h6" sx={{ pt: 1 }}>Finding it</Typography>
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
          <TextField label="Size, weight or colour (optional)" value={form.variantLabel} onChange={set('variantLabel')} disabled={editing} fullWidth
            helperText={editing ? 'Change this on the Sizes step.' : 'For example: Size 5, 2.9 lb, Blue. You can add the other sizes next.'} inputProps={{ maxLength: 40 }} />
          <TextField label="SKU (optional)" value={form.sku} onChange={set('sku')} fullWidth helperText={editing ? 'The code used in your stock lists' : 'Leave blank and we will make one'} inputProps={{ maxLength: 50 }} />
        </Stack>
        <TextField label="Search words (optional)" value={form.tags} onChange={set('tags')} error={!!show('tags')} helperText={show('tags') ?? 'Separate with commas, for example: left hand, junior, leather'} />
      </Stack>

      {error && <Alert severity="error" sx={{ mt: 2 }} data-testid="basics-error">{error}</Alert>}
      <Stack direction="row" spacing={1} sx={{ mt: 3 }}>
        <Button type="submit" variant="contained" disabled={save.isPending} data-testid="save-basics">{save.isPending ? 'Saving…' : editing ? 'Save and continue' : 'Save as draft and continue'}</Button>
      </Stack>
      {!editing && <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mt: 1 }}>The product is saved as a draft. Customers cannot see it until you publish it.</Typography>}
    </Box>
  );
};

export default BasicsStep;

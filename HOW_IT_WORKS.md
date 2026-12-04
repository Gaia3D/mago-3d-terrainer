# How mago 3DTerrainer works

This document explains how the input GeoTIFF files become quantized-mesh tiles: the conversion pipeline, the tiling scheme and the R-TIN mesh.
For the options and the usage, see the [MANUAL.md](MANUAL.md).

- [Conversion pipeline](#conversion-pipeline)
- [Tiling scheme](#tiling-scheme)
- [R-TIN mesh](#r-tin-mesh)

---

# Conversion pipeline

![Conversion pipeline: standardization, resize per depth, then the tiles of each depth in mosaic blocks](images/pipeline.svg)

The conversion has 3 stages.

1. **Standardization**: every input raster is split into parts of at most `-rasterMaxSize` pixels (default 4096), reprojected to EPSG:4326 and, with `-geoid`, the geoid height is added. The overlapping rasters keep their priority (`-priorityType`, `-priorityFile`).
2. **Resize per depth**: for each depth, a raster set is made with the pixel size of that depth (about the tile size ÷ 256). A raster coarser than that is used as is, so the low resolution data is never upsampled into a larger file.
3. **Tiles**: the tiles are generated depth by depth, from depth 0 to the max depth.

For each depth, the tiles are processed in **mosaic blocks** of `-mosaicSize` × `-mosaicSize` tiles (default 8 × 8).
The block also reads a ring of 1 tile around it, so the tiles at the block edge see the heights of their neighbours.
For each tile, a 256 × 256 height grid is sampled from the rasters of the depth, the mesh of the block is refined with R-TIN, and the tiles are written as `{L}/{X}/{Y}.terrain`.

The mesh is then split into the 4 children of every tile. They are the start meshes of the next depth, which refines them again with a finer raster and a smaller error limit.
So a tile is never built from nothing: it continues the mesh of its parent, and the parent and the children stay similar in shape.

A larger `-mosaicSize` processes more tiles at once (fewer blocks, fewer reads at the block edges) but needs more memory.

---

# Tiling scheme

![Geodetic tiling scheme: depth 0, 1 and 2, with the tile indices and the origin at the bottom left](images/tiling-scheme.svg)

The tiles follow the geodetic tiling scheme of Cesium (EPSG:4326, `GeographicTilingScheme`), the default scheme of `CesiumTerrainProvider`.

- Depth 0 has 2 × 1 tiles of 180° each. Every tile is split into 4 at the next depth, so depth `L` has 2<sup>L+1</sup> × 2<sup>L</sup> tiles of 180° ÷ 2<sup>L</sup>.
- `X` goes east from −180° and `Y` goes north from −90°: the origin is at the bottom left (TMS).
- Each tile is written as `{output}/{L}/{X}/{Y}.terrain`, and `layer.json` lists the available tiles and the extensions.

A tile holds a 256 × 256 height grid, so the pixel size that a depth can show is about its tile size ÷ 256.
The useful max depth follows the raster resolution: about depth 13 for 30 m pixels and depth 18 for 1 m pixels (see [Tile depth and source raster resolution guide](MANUAL.md#tile-depth-and-source-raster-resolution-guide)).
A deeper max depth adds tiles but no detail.

The same scheme is used for the other bodies (`--body moon`), only with the radius of the body.

## Web Mercator scheme

With `--tilingSchema mercator`, the tiles follow the Web Mercator tiling scheme of Cesium (EPSG:3857, `WebMercatorTilingScheme`).
This scheme has no poles, and CesiumJS also drapes Web Mercator imagery on geodetic terrain (see [Tiling scheme](MANUAL.md#tiling-scheme--tilingschema)).

- Depth 0 has 1 tile, from −180° to 180° in longitude and from −85.05° to 85.05° in latitude. Depth `L` has 2<sup>L</sup> × 2<sup>L</sup> tiles. The data beyond ±85.05° is not used.
- The tiles are split in the middle of the Web Mercator y, so they are smaller in latitude toward the poles. `X` and `Y` start at the bottom left (TMS), as in the geodetic scheme.
- A tile at depth `L` is as wide as a geodetic tile at depth `L − 1`, so the same raster needs a max depth one level deeper.

The mesh is built in (longitude, Web Mercator y), so its tiles are squares and the R-TIN below is the same for both schemes.
The vertices are converted to latitudes when the tile is written: the `v` of quantized-mesh is linear in the latitude between the south and the north of the tile, as CesiumJS decodes it.

---

# R-TIN mesh

Each tile mesh is a **Right-Triangulated Irregular Network** (R-TIN).
It starts from 2 triangles and is refined by splitting triangles on their longest edge, only where the terrain needs it.
So the flat areas keep few triangles and the rough areas get many.

![R-TIN refinement of one tile: 2 triangles, uniform bisection, adaptive refinement, result](images/rtin-refinement.svg)

1. **Start**: a tile without a parent mesh (depth 0) starts from 2 right triangles, split by the diagonal from the south-west to the north-east corner.
2. **Uniform bisection**: every triangle of this start mesh is split 4 times (3 times from depth 10), so the mesh follows the large shapes before the adaptive refinement. The other tiles start from the mesh of their parent instead.
3. **Adaptive refinement**: in each pass, the triangles that are too far from the raster are split. This repeats until no triangle needs it, at most 15 passes.

## Split rules

![R-TIN split rules: the longest-edge bisection with the neighbour, and the error criterion on a cross section](images/rtin-split.svg)

A triangle is split at the midpoint of its longest edge, and the new vertex takes its height from the raster.
The neighbour sharing that edge is split at the same time. If only one side was split, the new vertex would lie on the edge of the neighbour (a T-junction) and the surfaces could crack there.
Splitting both sides keeps the mesh conforming, inside a tile and across the tile edges.

A triangle is split when a raster sample inside it is farther from the triangle plane than the error limit `maxDiff`:

```
maxDiff = tile size × factor(depth) ÷ intensity
```

- `factor` grows with the depth: 1% below depth 5, 1.5% at depth 5–8, then 2% at depth 9 up to 7% from depth 17.
- `maxDiff` is scaled by `0.8 × (triangle size ÷ tile size) + 0.2`, so the small triangles get a smaller limit (down to 20%).
- A triangle is not split below the minimum triangle size of the depth, or when it covers less than 3 × 3 pixels.

With the default intensity 4 on Earth, the limit for a triangle as large as the tile is:

| Depth | Tile size | maxDiff |
|---:|---:|---:|
| 10 | 19.6 km | 147 m |
| 13 | 2.4 km | 37 m |
| 15 | 612 m | 9.2 m |
| 16 | 306 m | 5.0 m |
| 18 | 76 m | 1.3 m |

`-intensity` (1–16) divides the limit: a higher value gives more triangles and a closer surface, but a slower conversion and heavier tiles.


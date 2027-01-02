package com.gyp.desktop.pet;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.opengl.Matrix;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Minimal self-contained glTF 2.0 (.glb) static mesh loader for Android OpenGL ES 2.0 (no external libs). */
final class GlbModel {
    private static final String TAG = "GypGlbModel";

    static final class Prim {
        FloatBuffer posBuf, nrmBuf, uvBuf; // separate tight non-interleaved buffers (stride = 0)
        int vertexCount;
        float[] baseColor = new float[]{1f, 1f, 1f, 1f};
        byte[] texBytes;
        int texId = -1;
    }

    private static final class PrimGeom {
        float[] wpos, wnrm, uv;
        int[] indices;
        JSONObject primObj;
    }

    final List<Prim> prims = new ArrayList<>();

    static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        return out.toByteArray();
    }

    private static int typeComponents(String t) {
        if ("SCALAR".equals(t)) return 1;
        if ("VEC2".equals(t)) return 2;
        if ("VEC3".equals(t)) return 3;
        if ("VEC4".equals(t) || "MAT4".equals(t)) return 4;
        return 1;
    }

    private static int compByteSize(int ct) {
        switch (ct) {
            case 5126: case 5125: return 4;
            case 5123: case 5122: return 2;
            default: return 1;
        }
    }

    private static final class Ctx {
        JSONObject json;
        byte[] bin;

        float[] accessor(int idx, int overrideComps) {
            try {
                JSONObject acc = json.getJSONArray("accessors").getJSONObject(idx);
                int bvIndex = acc.getInt("bufferView");
                JSONObject bv = json.getJSONArray("bufferViews").getJSONObject(bvIndex);
                int base = bv.optInt("byteOffset", 0) + acc.optInt("byteOffset", 0);
                int count = acc.getInt("count");
                int compType = acc.getInt("componentType");
                boolean norm = acc.optBoolean("normalized", false);
                int comps = overrideComps > 0 ? overrideComps : typeComponents(acc.getString("type"));
                int compSize = compByteSize(compType);
                int stride = bv.optInt("byteStride", comps * compSize);
                float[] out = new float[count * comps];
                ByteBuffer b = ByteBuffer.wrap(bin).order(ByteOrder.LITTLE_ENDIAN);
                for (int i = 0; i < count; i++) {
                    int p = base + i * stride;
                    for (int c = 0; c < comps; c++) {
                        int q = p + c * compSize;
                        float v;
                        switch (compType) {
                            case 5126: v = b.getFloat(q); break;
                            case 5123: { int u = b.getShort(q) & 0xffff; v = norm ? u / 65535f : u; break; }
                            case 5125: { long u = b.getInt(q) & 0xffffffffL; v = (float) u; break; }
                            case 5121: { int u = b.get(q) & 0xff; v = norm ? u / 255f : u; break; }
                            case 5122: v = b.getShort(q); break;
                            case 5120: v = b.get(q); break;
                            default: v = 0f;
                        }
                        out[i * comps + c] = v;
                    }
                }
                return out;
            } catch (Exception e) {
                return null;
            }
        }

        byte[] sliceBufferView(int bvIndex) throws Exception {
            JSONObject bv = json.getJSONArray("bufferViews").getJSONObject(bvIndex);
            int off = bv.optInt("byteOffset", 0);
            int len = bv.getInt("byteLength");
            int copy = Math.min(len, bin.length - off);
            byte[] out = new byte[Math.max(0, copy)];
            if (copy > 0) System.arraycopy(bin, off, out, 0, copy);
            return out;
        }
    }

    boolean load(InputStream glbIn) throws Exception {
        byte[] data = readAll(glbIn);
        ByteBuffer b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        if (data.length < 20 || b.getInt(0) != 0x46546C67) throw new Exception("不是有效的 GLB 文件");
        int len = b.getInt(8);
        int pos = 12;
        JSONObject json = null;
        byte[] bin = null;
        while (pos + 8 <= len && pos + 8 <= data.length) {
            int chunkLen = b.getInt(pos);
            int chunkType = b.getInt(pos + 4);
            if (chunkLen < 0 || pos + 8 + chunkLen > data.length) break;
            if (chunkType == 0x4E4F534A) {
                json = new JSONObject(new String(data, pos + 8, chunkLen, StandardCharsets.UTF_8));
            } else if (chunkType == 0x004E4942) {
                bin = new byte[chunkLen];
                System.arraycopy(data, pos + 8, bin, 0, chunkLen);
            }
            pos += 8 + chunkLen;
        }
        if (json == null || bin == null) throw new Exception("GLB 缺少 JSON 或 BIN 块");

        Ctx ctx = new Ctx();
        ctx.json = json;
        ctx.bin = bin;

        // 1. Collect (meshIndex, worldMatrix) instances from default scene graph
        List<Integer> instMeshes = new ArrayList<>();
        List<float[]> instMats = new ArrayList<>();
        JSONArray nodes = json.optJSONArray("nodes");
        JSONArray scenes = json.optJSONArray("scenes");
        int sceneIdx = json.optInt("scene", 0);
        JSONArray rootNodes = (scenes != null && sceneIdx < scenes.length()) ? scenes.getJSONObject(sceneIdx).optJSONArray("nodes") : null;
        if (rootNodes != null && nodes != null) {
            for (int i = 0; i < rootNodes.length(); i++) collectNode(rootNodes.getInt(i), identity(), nodes, instMeshes, instMats, 0);
        }
        JSONArray meshes = json.getJSONArray("meshes");
        if (instMeshes.isEmpty()) {
            for (int i = 0; i < meshes.length(); i++) { instMeshes.add(i); instMats.add(identity()); }
        }

        // 2. Build flat list of primitive geometry in world coordinates
        List<PrimGeom> geoms = new ArrayList<>();
        for (int m = 0; m < instMeshes.size(); m++) {
            JSONObject mesh = meshes.getJSONObject(instMeshes.get(m));
            JSONArray primsArr = mesh.getJSONArray("primitives");
            float[] wm = instMats.get(m);
            for (int p = 0; p < primsArr.length(); p++) {
                JSONObject prim = primsArr.getJSONObject(p);
                JSONObject attrs = prim.getJSONObject("attributes");
                float[] posArr = ctx.accessor(attrs.getInt("POSITION"), 3);
                if (posArr == null) continue;
                float[] nrm = attrs.has("NORMAL") ? ctx.accessor(attrs.getInt("NORMAL"), 3) : null;
                float[] uv = attrs.has("TEXCOORD_0") ? ctx.accessor(attrs.getInt("TEXCOORD_0"), 2) : null;
                int vCount = posArr.length / 3;
                float[] wpos = new float[posArr.length];
                float[] wnrm = nrm != null ? new float[nrm.length] : null;
                for (int i = 0; i < vCount; i++) {
                    float x = posArr[i * 3], y = posArr[i * 3 + 1], z = posArr[i * 3 + 2];
                    wpos[i * 3]     = wm[0] * x + wm[4] * y + wm[8] * z + wm[12];
                    wpos[i * 3 + 1] = wm[1] * x + wm[5] * y + wm[9] * z + wm[13];
                    wpos[i * 3 + 2] = wm[2] * x + wm[6] * y + wm[10] * z + wm[14];
                    if (wnrm != null && (i * 3 + 2) < nrm.length) {
                        float nx = nrm[i * 3], ny = nrm[i * 3 + 1], nz = nrm[i * 3 + 2];
                        float wx = wm[0] * nx + wm[4] * ny + wm[8] * nz;
                        float wy = wm[1] * nx + wm[5] * ny + wm[9] * nz;
                        float wz = wm[2] * nx + wm[6] * ny + wm[10] * nz;
                        float l = (float) Math.sqrt(wx * wx + wy * wy + wz * wz);
                        if (l < 1e-6f) l = 1f;
                        wnrm[i * 3] = wx / l; wnrm[i * 3 + 1] = wy / l; wnrm[i * 3 + 2] = wz / l;
                    }
                }
                int[] indices = null;
                if (prim.has("indices")) {
                    float[] idxF = ctx.accessor(prim.getInt("indices"), 1);
                    if (idxF != null) {
                        indices = new int[idxF.length];
                        for (int i = 0; i < idxF.length; i++) indices[i] = Math.round(idxF[i]);
                    }
                }
                PrimGeom g = new PrimGeom();
                g.wpos = wpos; g.wnrm = wnrm; g.uv = uv; g.indices = indices; g.primObj = prim;
                geoms.add(g);
            }
        }

        // 3. Global bounding box -> center & uniform normalize (preserve proportions)
        float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE, minZ = Float.MAX_VALUE;
        float maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE, maxZ = -Float.MAX_VALUE;
        for (PrimGeom g : geoms) {
            for (int i = 0; i < g.wpos.length / 3; i++) {
                float x = g.wpos[i * 3], y = g.wpos[i * 3 + 1], z = g.wpos[i * 3 + 2];
                if (x < minX) minX = x; if (x > maxX) maxX = x;
                if (y < minY) minY = y; if (y > maxY) maxY = y;
                if (z < minZ) minZ = z; if (z > maxZ) maxZ = z;
            }
        }
        float cx = (minX + maxX) * 0.5f, cy = (minY + maxY) * 0.5f, cz = (minZ + maxZ) * 0.5f;
        float maxDim = Math.max(maxX - minX, Math.max(maxY - minY, maxZ - minZ));
        if (maxDim < 1e-6f) maxDim = 1f;
        float normScale = 1.42f / maxDim;

        Map<Integer, byte[]> texBytesByImage = new HashMap<>();

        for (PrimGeom g : geoms) {
            int vCount = g.wpos.length / 3;
            int outCount = g.indices != null ? g.indices.length : vCount;
            float[] parr = new float[outCount * 3];
            float[] narr = new float[outCount * 3];
            float[] uarr = new float[outCount * 2];
            for (int k = 0; k < outCount; k++) {
                int vi = g.indices != null ? g.indices[k] : k;
                if (vi < 0 || vi >= vCount) continue;
                parr[k * 3]     = (g.wpos[vi * 3] - cx) * normScale;
                parr[k * 3 + 1] = (g.wpos[vi * 3 + 1] - cy) * normScale;
                parr[k * 3 + 2] = (g.wpos[vi * 3 + 2] - cz) * normScale;
                if (g.wnrm != null) {
                    narr[k * 3]     = g.wnrm[vi * 3];
                    narr[k * 3 + 1] = g.wnrm[vi * 3 + 1];
                    narr[k * 3 + 2] = g.wnrm[vi * 3 + 2];
                } else {
                    narr[k * 3 + 2] = 1f;
                }
                if (g.uv != null && (vi * 2 + 1) < g.uv.length) {
                    uarr[k * 2]     = g.uv[vi * 2];
                    uarr[k * 2 + 1] = g.uv[vi * 2 + 1];
                }
            }

            Prim gp = new Prim();
            gp.posBuf = allocFloats(parr);
            gp.nrmBuf = allocFloats(narr);
            gp.uvBuf = allocFloats(uarr);
            gp.vertexCount = outCount;

            if (g.primObj.has("material")) {
                JSONObject mat = json.getJSONArray("materials").getJSONObject(g.primObj.getInt("material"));
                JSONObject pbr = mat.optJSONObject("pbrMetallicRoughness");
                if (pbr != null) {
                    JSONArray bc = pbr.optJSONArray("baseColorFactor");
                    if (bc != null && bc.length() >= 4) {
                        for (int c = 0; c < 4; c++) gp.baseColor[c] = (float) bc.getDouble(c);
                    }
                    JSONObject bct = pbr.optJSONObject("baseColorTexture");
                    if (bct != null) {
                        int texIdx = bct.getInt("index");
                        JSONObject texObj = json.getJSONArray("textures").getJSONObject(texIdx);
                        int srcIdx = texObj.getInt("source");
                        if (texBytesByImage.containsKey(srcIdx)) {
                            gp.texBytes = texBytesByImage.get(srcIdx);
                        } else {
                            byte[] tb = null;
                            JSONObject img = json.getJSONArray("images").getJSONObject(srcIdx);
                            if (img.has("bufferView")) tb = ctx.sliceBufferView(img.getInt("bufferView"));
                            else if (img.optString("uri", "").startsWith("data:")) {
                                String uri = img.optString("uri");
                                int comma = uri.indexOf(',');
                                if (comma > 0) tb = android.util.Base64.decode(uri.substring(comma + 1), android.util.Base64.DEFAULT);
                            }
                            texBytesByImage.put(srcIdx, tb);
                            gp.texBytes = tb;
                        }
                    }
                }
            }
            prims.add(gp);
        }
        Log.i(TAG, "GLB parsed prims=" + prims.size() + " verts=" + totalVerts()
                + " worldSize=" + String.format(java.util.Locale.US, "%.2fx%.2fx%.2f", maxX - minX, maxY - minY, maxZ - minZ));
        return true;
    }

    private static void collectNode(int nodeIdx, float[] parentMat, JSONArray nodes,
                                    List<Integer> instMeshes, List<float[]> instMats, int depth) {
        if (depth > 64 || nodes == null || nodeIdx < 0 || nodeIdx >= nodes.length()) return;
        JSONObject node = nodes.optJSONObject(nodeIdx);
        if (node == null) return;
        float[] world = new float[16];
        Matrix.multiplyMM(world, 0, parentMat, 0, nodeLocalMatrix(node), 0);
        if (node.optInt("mesh", -1) >= 0) {
            instMeshes.add(node.optInt("mesh", -1));
            instMats.add(world);
        }
        JSONArray children = node.optJSONArray("children");
        if (children != null) {
            for (int i = 0; i < children.length(); i++) collectNode(children.optInt(i, -1), world, nodes, instMeshes, instMats, depth + 1);
        }
    }

    private static float[] nodeLocalMatrix(JSONObject node) {
        try {
            if (node.has("matrix")) {
                JSONArray m = node.getJSONArray("matrix");
                float[] out = new float[16];
                for (int i = 0; i < 16; i++) out[i] = (float) m.getDouble(i);
                return out;
            }
            float[] t = new float[]{0f, 0f, 0f};
            if (node.has("translation")) {
                JSONArray a = node.getJSONArray("translation");
                t[0] = (float) a.getDouble(0); t[1] = (float) a.getDouble(1); t[2] = (float) a.getDouble(2);
            }
            float[] q = new float[]{0f, 0f, 0f, 1f};
            if (node.has("rotation")) {
                JSONArray a = node.getJSONArray("rotation");
                q[0] = (float) a.getDouble(0); q[1] = (float) a.getDouble(1); q[2] = (float) a.getDouble(2); q[3] = (float) a.getDouble(3);
            }
            float[] s = new float[]{1f, 1f, 1f};
            if (node.has("scale")) {
                JSONArray a = node.getJSONArray("scale");
                s[0] = (float) a.getDouble(0); s[1] = (float) a.getDouble(1); s[2] = (float) a.getDouble(2);
            }
            float[] out = new float[16];
            float x = q[0], y = q[1], z = q[2], w = q[3];
            float l = (float) Math.sqrt(x * x + y * y + z * z + w * w);
            if (l > 1e-6f) { x /= l; y /= l; z /= l; w /= l; }
            float xx = x * x, yy = y * y, zz = z * z;
            float xy = x * y, xz = x * z, yz = y * z;
            float wx = w * x, wy = w * y, wz = w * z;
            out[0] = (1 - 2 * (yy + zz)) * s[0];
            out[1] = (2 * (xy + wz)) * s[0];
            out[2] = (2 * (xz - wy)) * s[0];
            out[4] = (2 * (xy - wz)) * s[1];
            out[5] = (1 - 2 * (xx + zz)) * s[1];
            out[6] = (2 * (yz + wx)) * s[1];
            out[8] = (2 * (xz + wy)) * s[2];
            out[9] = (2 * (yz - wx)) * s[2];
            out[10] = (1 - 2 * (xx + yy)) * s[2];
            out[12] = t[0]; out[13] = t[1]; out[14] = t[2]; out[15] = 1f;
            return out;
        } catch (Exception e) {
            return identity();
        }
    }

    private static float[] identity() {
        float[] m = new float[16];
        Matrix.setIdentityM(m, 0);
        return m;
    }

    int totalVerts() {
        int sum = 0;
        for (Prim p : prims) sum += p.vertexCount;
        return sum;
    }

    /** Must be called on GL thread. */
    void uploadTextures() {
        for (Prim p : prims) {
            if (p.texBytes == null || p.texId >= 0) continue;
            try {
                Bitmap bmp = BitmapFactory.decodeByteArray(p.texBytes, 0, p.texBytes.length);
                if (bmp == null) continue;
                if (bmp.getWidth() > 2048 || bmp.getHeight() > 2048) {
                    float ts = 2048f / Math.max(bmp.getWidth(), bmp.getHeight());
                    int tw = Math.max(1, Math.round(bmp.getWidth() * ts));
                    int th = Math.max(1, Math.round(bmp.getHeight() * ts));
                    Bitmap scaledBmp = Bitmap.createScaledBitmap(bmp, tw, th, true);
                    bmp.recycle();
                    bmp = scaledBmp;
                }
                int[] ids = new int[1];
                GLES20.glGenTextures(1, ids, 0);
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0]);
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0);
                GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_REPEAT);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_REPEAT);
                p.texId = ids[0];
                bmp.recycle();
            } catch (Exception e) {
                Log.w(TAG, "texture upload failed", e);
            }
        }
    }

    void draw(int aPos, int aNormal, int aUV, int uTex, int uHasTex, int uColor) {
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        GLES20.glDisable(GLES20.GL_CULL_FACE);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        for (Prim p : prims) {
            if (p.vertexCount <= 0) continue;
            GLES20.glEnableVertexAttribArray(aPos);
            GLES20.glEnableVertexAttribArray(aNormal);
            GLES20.glEnableVertexAttribArray(aUV);
            p.posBuf.position(0);
            p.nrmBuf.position(0);
            p.uvBuf.position(0);
            GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 0, p.posBuf);
            GLES20.glVertexAttribPointer(aNormal, 3, GLES20.GL_FLOAT, false, 0, p.nrmBuf);
            GLES20.glVertexAttribPointer(aUV, 2, GLES20.GL_FLOAT, false, 0, p.uvBuf);

            if (p.texId >= 0) {
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, p.texId);
                GLES20.glUniform1i(uTex, 0);
                GLES20.glUniform1i(uHasTex, 1);
            } else {
                GLES20.glUniform1i(uHasTex, 0);
            }
            GLES20.glUniform4f(uColor, p.baseColor[0], p.baseColor[1], p.baseColor[2], p.baseColor[3]);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, p.vertexCount);
            GLES20.glDisableVertexAttribArray(aPos);
            GLES20.glDisableVertexAttribArray(aNormal);
            GLES20.glDisableVertexAttribArray(aUV);
        }
    }

    private static FloatBuffer allocFloats(float[] arr) {
        ByteBuffer bb = ByteBuffer.allocateDirect(arr.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        FloatBuffer fb = bb.asFloatBuffer();
        fb.put(arr).position(0);
        return fb;
    }

    void releaseGl() {
        for (Prim p : prims) {
            if (p.texId >= 0) {
                try { GLES20.glDeleteTextures(1, new int[]{p.texId}, 0); } catch (Exception ignored) {}
                p.texId = -1;
            }
        }
    }
}

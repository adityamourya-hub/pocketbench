package io.github.adityamouryahub.pocketbench.engine

import io.github.adityamouryahub.pocketbench.run.SessionStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelCatalogTest {
    @Test
    fun `quantization is read from common file names`() {
        val expected =
            mapOf(
                "LFM2.5-230M-Q4_K_M.gguf" to "Q4_K_M",
                "gemma-4-31B-it-UD-Q2_K_XL.gguf" to "UD-Q2_K_XL",
                "smollm2-360m-instruct-q8_0.gguf" to "Q8_0",
                "model.IQ3_XXS.gguf" to "IQ3_XXS",
                "model-f16.gguf" to "F16",
                "mystery.gguf" to "unknown",
            )
        assertEquals(expected, expected.keys.associateWith(CatalogModel::quantizationOf))
    }

    @Test
    fun `a pasted link becomes a model with a safe id`() {
        val model = CatalogModel.fromUrl(" https://huggingface.co/a/b/resolve/main/My%20Model+v1-Q4_0.gguf?download=true ")!!
        assertEquals("My%20Model+v1-Q4_0.gguf", model.fileName)
        assertTrue(model.id, SessionStore.VALID_ID.matches(model.id))
    }

    @Test
    fun `links that cannot work are refused`() {
        for (bad in listOf("", "http://x.com/a.gguf", "https://huggingface.co/a/b", "https://x.com/a.bin", "https://x.com/a b.gguf", "https://x.com/.gguf")) {
            assertNull(bad, CatalogModel.fromUrl(bad))
        }
    }

    @Test
    fun `built-in models have unique ids that adb may use`() {
        val ids = CatalogModel.BUILT_IN.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(ids.all(SessionStore.VALID_ID::matches))
        assertTrue(CatalogModel.BUILT_IN.all { CatalogModel.fromUrl(it.url) != null })
    }
}

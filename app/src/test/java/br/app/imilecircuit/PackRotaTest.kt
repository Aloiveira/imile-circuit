package br.app.imilecircuit

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** Preferências em memória, para testar as regras sem celular. */
internal class FakePrefs : SharedPreferences {
    val m = HashMap<String, Any?>()
    override fun getAll() = HashMap(m)
    override fun getString(k: String, d: String?) = m[k] as String? ?: d
    @Suppress("UNCHECKED_CAST") override fun getStringSet(k: String, d: MutableSet<String>?) = (m[k] as Set<String>?)?.toMutableSet() ?: d
    override fun getInt(k: String, d: Int) = m[k] as Int? ?: d
    override fun getLong(k: String, d: Long) = m[k] as Long? ?: d
    override fun getFloat(k: String, d: Float) = m[k] as Float? ?: d
    override fun getBoolean(k: String, d: Boolean) = m[k] as Boolean? ?: d
    override fun contains(k: String) = k in m
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun edit() = object : SharedPreferences.Editor {
        private fun set(k: String, v: Any?) = apply { m[k] = v }
        override fun putString(k: String, v: String?) = set(k, v)
        override fun putStringSet(k: String, v: MutableSet<String>?) = set(k, v?.toSet())
        override fun putInt(k: String, v: Int) = set(k, v)
        override fun putLong(k: String, v: Long) = set(k, v)
        override fun putFloat(k: String, v: Float) = set(k, v)
        override fun putBoolean(k: String, v: Boolean) = set(k, v)
        override fun remove(k: String) = apply { m.remove(k) }
        override fun clear() = apply { m.clear() }
        override fun commit() = true
        override fun apply() {}
    }
}
internal class FakeCtx : ContextWrapper(null) {
    val all = HashMap<String, FakePrefs>()
    override fun getSharedPreferences(n: String, mode: Int): SharedPreferences = all.getOrPut(n) { FakePrefs() }
    override fun getApplicationContext(): Context = this
}

class PackRotaTest {
    private val ctx = FakeCtx()
    private val tail = ",Jardim Um,São Paulo,São Paulo"
    private fun d(name: String, addr: String, count: Int = 1) = Address.split(addr, name, count) ?: error("não leu: $addr")
    private fun stops(vararg l: Delivery) = Organizer.stops(ctx, l.toList())
    private fun titles(vararg a: String) = a.map { stops(d("Ana", it + tail)).single().title }

    @Before fun clean() { Streets.source = { _, _ -> null }; Streets.reset(); Memory.reload(); Organizer.invalidate(); Store.clear(ctx); ctx.all.clear(); Store.beginRead() }

    // ---- formato da tela
    @Test fun cardNovoComPrazoJunto() {
        assertEquals("Rua Felix 78 casa,Jardim Um,São Paulo,São Paulo", CardText.address("Rua Felix 78 casa,Jardim Um,São Paulo,São Paulo\nExcedendo SLA: 1D16h"))
        assertEquals("rua b 280,Jardim Um,São Paulo,São Paulo", CardText.address("rua b 280,Jardim Um,São Paulo,São Paulo\nSLA: 5D7h"))
        assertEquals("Rua Felix,78,Jardim Um,São Paulo,São Paulo", CardText.address("Rua Felix,78,Jardim Um,São Paulo,São Paulo"))
        listOf("Maria (1)", "Maria (1)\nRua X 1,A,São Paulo,São Paulo", "Excedendo SLA(1)", "SLA +3–5h(17)", "Notas Rápidas", "1.662km", "D2D", "D00000000000\nv2.3.34\n2026-12-22",
            "Horário de atualização: 2026-12-22 07:26:10").forEach { assertNull(it, CardText.address(it)) }
    }
    @Test fun totalDoDia() {
        assertEquals(114, CardText.dayTotal("Tarefas de Hoje\n114\nTarefas prontas. Comece as entregas AGORA!"))
        assertEquals(65, CardText.dayTotal("Tarefas de Hoje 65"))
        assertNull(CardText.dayTotal("Tarefas de Hoje"))
    }

    // ---- entregas que sumiam
    private fun read(vararg l: Delivery): Int { Store.beginRead(); Store.add(ctx, l.toList(), true); return Store.seenSize() }
    @Test fun mesmoNomeEnderecosDiferentes() {
        assertEquals(2, read(d("Maria Silva", "Rua X Um 100 ap 12$tail"), d("Maria Silva", "Rua X Um 100 ap 34$tail")))
        assertEquals(4, read(d("Maria Silva", "Rua X Um 100 Bloco A ap 12$tail"), d("Maria Silva", "Rua X Um 100 Bloco B ap 12$tail"),
            d("Maria Silva", "Rua 7 de Setembro 100$tail"), d("Maria Silva", "Rua 7 de Setembro 250$tail")))
        assertEquals(6, Store.size(ctx))
    }
    @Test fun mesmaEntregaLidaDeNovoNaoDuplica() {
        val a = d("Maria Silva", "Rua X Um 100 ap 12$tail", 2)
        assertEquals(1, read(a, a, d("Maria Silva", "Rua X Um, 100 ap 12$tail", 2)))
        assertEquals(1, read(a)); assertEquals(1, Store.size(ctx)); assertEquals(2, Store.seenPackages())
    }
    @Test fun removidaNaoVoltaSozinha() {
        val a = d("Ana", "Rua A Um 1$tail"); read(a, d("Bia", "Rua A Um 2$tail")); Store.removeAll(ctx, listOf(a)); assertEquals(1, Store.seenSize())
        Store.add(ctx, listOf(a), passive = true); assertEquals(1, Store.size(ctx)); read(a); assertEquals(2, Store.size(ctx))
    }
    @Test fun parcialSoJuntaPorPalavraInteira() {
        val p = Address.loose("Rua X Um 10", "Maria Silva", 1)
        assertEquals(2, read(p, d("Maria Silva", "Rua X Um 100 ap 12$tail")))
    }
    @Test fun fotoContinuaTolerante() {
        val direct = d("Maria Silva", "Rua das Flores 100 ap 12$tail")
        assertEquals(1, read(direct, d("Maria Silva", "Rua das Floras 100 ap 12$tail").copy(ocr = true)))
        assertEquals("Rua das Flores", Store.all(ctx).single().street)
    }
    @Test fun contaSoOQueFoiLidoAgora() {
        read(d("Ana", "Rua A Um 1$tail"), d("Bia", "Rua A Um 2$tail")); assertEquals(1, read(d("Bia", "Rua A Um 2$tail"))); assertEquals(2, Store.size(ctx))
    }

    // ---- endereços
    @Test fun nomesDeRua() {
        assertEquals(listOf("Rua 7, 120", "Rua C, 10", "Rua da Chácara, 50", "Rua 7 de Setembro, 100", "Rua 25 de Março, 10", "Rua Xis, 342", "Rua Xis, 100", "Rua Xis, 100"),
            titles("Rua 7, 120", "Rua C, 10", "Rua da Chácara, 50", "Rua 7 de Setembro, 100", "Rua 25 de Março 10", "Rua Xis 342 casa 15", "Rua Xis nº 100", "Rua Xis 100 casa 2"))
    }
    @Test fun memoriaNaoTrocaRua() {
        stops(d("Ana", "Rua São João 5$tail"), d("Ana", "Rua Mario Silva 5$tail"))
        assertEquals(listOf("Avenida São João, 100", "Rua Maria Silva, 50", "Rua São João, 9"), titles("Avenida São João 100", "Rua Maria Silva 50", "sao joao 9"))
        val st = stops(d("Zé", "Rua Qualquer 1$tail")).single(); Organizer.correct(ctx, st, "Avenida São João", "77")
        assertEquals("Avenida São João, 77", stops(d("Zé", "Rua Qualquer 1$tail")).single().title)
    }
    @Test fun ruaEAvenidaPerguntam() {
        val a = d("Ana", "Rua São João 100$tail"); val b = d("Bia", "Avenida São João 100$tail")
        val s = stops(a, b); assertEquals(2, s.size); assertEquals(1, Organizer.suggestions(ctx, s).size)
        Organizer.merge(ctx, s[0], s[1]); assertEquals(1, stops(a, b).size)
    }
    @Test fun referenciaNaoAtrapalha() {
        assertEquals(listOf("Rua Cabaxi, 700", "Rua Cabaxi, 700", "Rua Cabaxi, 700", "Rua Cabaxi, 710"), titles("Rua Cabaxi 700 casa 2",
            "Rua Cabaxi, próximo ao bar do Zé, próximo ao cabeleireiro, número 700 lá no finalzinho", "Rua Cabaxi perto do mercado 700", "Rua Cabaxi 710 próximo ao bar 55"))
        val s = stops(d("Ana", "Rua Cabaxi, próximo ao bar, número 700$tail"), d("Bia", "Rua Cabaxi 700 ap 34$tail", 2)); assertEquals(1, s.size); assertEquals(3, s[0].packages)
        val row = Xlsx.rows(s).single(); assertEquals("Rua Cabaxi, 700", row[0]); assertEquals("Ana / Bia", row[6])
    }
    @Test fun casosDoVerificador() {
        val casos = listOf(
            "Rua Cabaxi, próximo ao bar, 700 casa 2" to "Rua Cabaxi, 700", "Rua Cabaxi, perto do mercado, 700 ap 34" to "Rua Cabaxi, 700", "Rua Cabaxi, próximo ao bar, casa 2" to "Rua Cabaxi",
            "Rua Cabaxi, ao lado do nº 500, nº 520" to "Rua Cabaxi, 520", "Rua Cabaxi esquina com Rua Tal 120" to "Rua Cabaxi, 120", "Rua José L. Ferreira, 45" to "Rua José L Ferreira, 45", "Rua José T. Lima, 45" to "Rua José T Lima, 45",
            "Rua Casa do Ator, 500" to "Rua Casa do Ator, 500", "Rua 3 Irmãos, 45" to "Rua 3 Irmãos, 45", "Viela 3 casa 15" to "Viela 3", "Rua 7, próximo ao bar, número 120" to "Rua 7, 120", "Rua Projetada 5, 120" to "Rua Projetada 5, 120",
            "Rua Perto do Céu, 100" to "Rua Perto do Céu, 100", "Rua do Lado, 40" to "Rua do Lado, 40", "Rua da Esquina, 20" to "Rua da Esquina, 20", "R.Tomás Aquino. 41 BL 3 AP 12" to "Rua Tomás Aquino, 41",
            "Rua E, 50" to "Rua E, 50", "Rua Xis 100a" to "Rua Xis, 100A", "Rua Xis n 100" to "Rua Xis, 100", "Rua Xis nº: 100" to "Rua Xis, 100", "Rua N, 100" to "Rua N, 100", "Rua Xis 1.200" to "Rua Xis, 1200", "Rua Xis 100-A" to "Rua Xis, 100A",
            "Avenida 9 de Julho, 1500" to "Avenida 9 de Julho, 1500", "Estrada Xis km 22, 1500" to "Estrada Xis, 1500", "Rua Xis quadra 2 lote 5 nº 80" to "Rua Xis, 80", "Rua Xis casa 15" to "Rua Xis", "Rua Xis s/n casa 2" to "Rua Xis", "Rua Xis 342 bloco19 apt10" to "Rua Xis, 342",
            "Rua Ipanema 11 98765-4321 nº 88" to "Rua Ipanema, 88", "Rua Ipanema (11) 987654321 88" to "Rua Ipanema, 88", "Rua Sabara 05858001 210" to "Rua Sabara, 210", "Rua Sabara 05858-001, 210" to "Rua Sabara, 210",
            "Rua Dois Irmãos 33 A" to "Rua Dois Irmãos, 33A", "Rua Longa,104,A casa" to "Rua Longa, 104", "Rua Caiapo, 340-ap 12" to "Rua Caiapo, 340", "Rua Caiapo nro 340" to "Rua Caiapo, 340", "Rua Caiapo 100/102" to "Rua Caiapo, 100",
            "Rua General 2 de Julho 18" to "Rua General 2 de Julho, 18", "Rua João XXIII, 5" to "Rua João XXIII, 5", "Rua Ipanema tel 11987654321 88" to "Rua Ipanema, 88", "Rua Caiapo - 340" to "Rua Caiapo, 340",
            "Rua Caiapo em frente a escola 12 de outubro, 340" to "Rua Caiapo, 340")
        assertEquals(casos.map { it.second }, casos.map { (a, _) -> Memory.reload(); Organizer.invalidate(); titles(a).single() })
    }
    @Test fun nomesParecidosNaoSeConfundem() {
        stops(d("Ana", "Rua Mario Silva 5$tail")); assertEquals(listOf("Maria Silva, 50"), titles("Maria Silva 50"))
        assertEquals(2, stops(d("Ana", "Rua Parque do Sol 100$tail"), d("Bia", "Rua do Sol 100$tail")).size)
        assertEquals(1, stops(d("Ana", "Rua E 50$tail"), d("Bia", "Rua E, 50$tail")).size)
    }
    @Test fun correcaoManualValeComoDigitada() {
        for ((r, n, t) in listOf(Triple("Rua Casa do Ator", "500", "Rua Casa do Ator, 500"), Triple("Rua Perto do Céu", "100-A", "Rua Perto do Céu, 100A"), Triple("Rua José L. Lima", "7", "Rua José L Lima, 7"))) {
            Organizer.correct(ctx, stops(d("Zé", "Rua Torta 1$tail")).single(), r, n); assertEquals(t, stops(d("Zé", "Rua Torta 1$tail")).single().title); assertEquals("São Paulo", stops(d("Zé", "Rua Torta 1$tail")).single().city)
        }
        assertTrue(Memory.correctionList(ctx).none { it.second.contains('\t') })
    }
    @Test fun estradaLembraParaOutrosNumeros() {
        val e = d("Ana", "Estrada Longa Velha 700$tail"); val e2 = d("Edu", "Estrada Longa Velha 700$tail"); val r = d("Bia", "Rua Longa Velha 700$tail"); val n = d("Caio", "Longa Velha 700$tail")
        val s = stops(e, e2, r); assertEquals(2, s.size); Organizer.merge(ctx, s[0], s[1])
        assertEquals("Estrada Longa Velha, 700", stops(r, n, e, e2).single().title)
        assertEquals(1, stops(d("Ana", "Estrada Longa Velha 900$tail"), d("Bia", "Rua Longa Velha 900$tail")).size)
        Organizer.separate(ctx, stops(r, e).single()); assertEquals(2, stops(r, e).size)
    }
    @Test fun nomeQuaseIgualPergunta() {
        val s = stops(d("Ana", "Rua Mario Silva Santos 100$tail"), d("Bia", "Rua Maria Silva Santos 100$tail")); assertEquals(2, s.size); assertEquals(1, Organizer.suggestions(ctx, s).size)
    }
    @Test fun naoSugereDepoisDoNao() {
        val s = stops(d("Ana", "Rua São João 100$tail"), d("Bia", "Avenida São João 100$tail")); Organizer.reject(ctx, s[0], s[1])
        assertTrue(Organizer.suggestions(ctx, s).isEmpty())
    }
    @Test fun cidadeDaMinoriaFica() {
        val l = (1..20).map { d("C$it", "Rua Longa $it$tail") } + d("Bia", "Rua Curta 9,Centro,Taboão da Serra,São Paulo")
        assertEquals("Taboão da Serra", Organizer.stops(ctx, l).single { it.street == "Rua Curta" }.city)
    }
    @Test fun condominio() {
        assertEquals(2, stops(d("Ana", "Rua Longa 100 condomínio bloco 2$tail"), d("Bia", "Rua Longa 200 condomínio bloco 5$tail")).size)
        val s = stops(d("Ana", "Rua Longa 100 condomínio Casa Verde$tail"), d("Bia", "Rua Longa 200 condomínio Casa Verde$tail"))
        assertEquals(2, s.size); assertEquals(1, Organizer.suggestions(ctx, s).size); Organizer.merge(ctx, s[0], s[1])
        val one = stops(d("Ana", "Rua Longa 100 condomínio Casa Verde$tail"), d("Bia", "Rua Longa 200 condomínio Casa Verde$tail")); assertEquals(1, one.size)
        assertTrue(Xlsx.rows(one).single()[6].contains("nº"))
    }
    @Test fun ruaDoParqueJunta() = assertEquals(1, stops(d("Ana", "Rua do Parque 100$tail"), d("Bia", "Rua do Parque 100$tail")).size)
    @Test fun separarNaoApagaJuncaoAlheia() {
        val l = arrayOf(d("Ana", "Rua Joao Um 100$tail"), d("Bia", "Rua Pedro Dois 100$tail"), d("Caio", "Rua Joao Um 10$tail"))
        val s = stops(*l); Organizer.merge(ctx, s.single { it.title == "Rua Joao Um, 100" }, s.single { it.title == "Rua Pedro Dois, 100" })
        Organizer.separate(ctx, stops(*l).single { it.number == "10" }); assertEquals(2, stops(*l).size)
    }

    // ---- ganhos
    private fun rec(id: String, vararg l: Delivery) = Gains.record(ctx, Organizer.stops(ctx, l.toList()), id)
    private fun hist(day: String): JSONObject? = JSONObject(ctx.getSharedPreferences("config", 0).getString("historico", "{}")!!).optJSONObject(day)
    @Test fun ganhosPorDia() {
        val m = d("Ana", "Rua Longa 1$tail", 3).copy(day = "2026-12-21"); val n = d("Bia", "Rua Longa 2$tail", 2).copy(day = "2026-12-22")
        rec("a", m); assertEquals(3, Gains.packages(ctx, "2026-12-21")); assertEquals(0, Gains.packages(ctx, "2026-12-22"))
        rec("a", m, n); assertEquals(3, Gains.packages(ctx, "2026-12-21")); assertEquals(2, Gains.packages(ctx, "2026-12-22"))
    }
    @Test fun duasRotasSomamSemRepetir() {
        val a = d("Ana", "Rua Longa 1$tail", 3).copy(day = "2026-12-22"); val b = d("Bia", "Rua Longa 2$tail", 2).copy(day = "2026-12-22")
        rec("a", a); rec("b"); assertEquals(3, Gains.packages(ctx, "2026-12-22"))
        rec("b", b); assertEquals(5, Gains.packages(ctx, "2026-12-22")); assertEquals(2, hist("2026-12-22")!!.getInt("paradas"))
        rec("b", a, b); assertEquals(5, Gains.packages(ctx, "2026-12-22"))
        rec("a"); rec("b", b); assertEquals(2, Gains.packages(ctx, "2026-12-22"))
    }

    @Test fun fotoRelidaNaoContaDuasVezes() {
        val day = "2026-12-22"; val foto = d("Ana", "Rua Lris 20$tail", 3).copy(day = day, ocr = true); val certa = d("Ana", "Rua Iris 20$tail", 3).copy(day = day)
        rec("a", foto); rec("b", certa); assertEquals(3, Gains.packages(ctx, day)); assertEquals(1, hist(day)!!.getInt("paradas"))
        rec("c", foto, d("Bia", "Rua Iris 9$tail").copy(day = day, ocr = true)); assertEquals(4, Gains.packages(ctx, day))
    }
    @Test fun limparHistoricoMantemHoje() {
        val a = d("Ana", "Rua Longa 1$tail", 3).copy(day = "2026-12-22"); val b = d("Bia", "Rua Longa 2$tail", 2).copy(day = "2026-12-22"); val old = d("Caio", "Rua Longa 3$tail", 7).copy(day = "2026-12-21")
        rec("a", a); rec("b", b, old); Gains.clearBefore(ctx, "2026-12-22", "2026-12-21"); rec("b", b, old)
        assertEquals(5, Gains.packages(ctx, "2026-12-22")); assertNull(hist("2026-12-21"))
    }
    @Test fun removerDescontaDeTodasAsListas() {
        val a = d("Ana", "Rua Longa 1$tail", 3).copy(day = "2026-12-22"); val b = d("Bia", "Rua Longa 2$tail", 2).copy(day = "2026-12-22")
        rec("a", a, b); rec("b", a, b); Gains.forget(ctx, listOf(a)); rec("b", b); assertEquals(2, Gains.packages(ctx, "2026-12-22"))
    }
    @Test fun mesmoNomeDuasRotasDiretasSomam() {
        val day = "2026-12-22"; rec("a", d("Ana", "Rua Longa 1$tail", 3).copy(day = day)); rec("b", d("Ana", "Rua Curta 9$tail", 2).copy(day = day))
        assertEquals(5, Gains.packages(ctx, day))
    }

    @Test fun codigoDoPacote() {
        assertEquals("1234567890123", ScanStore.packageCode(listOf("999912345678901234567890123456789012345", "1234567890123")))
        assertNull(ScanStore.packageCode(listOf("999912345678901234567890123456789012345")))
    }
    @Test fun numeroNaFrenteNaoRepete() = assertEquals("512, Rua Amora", stops(d("Ana", "512,Rua Amora$tail")).single().title)

    // ---- conferência do total
    @Test fun conferencia() {
        assertEquals("Pronto! 114 de 114 pacotes ✓ · 85 paradas", Tally(114, 107, 114, 107).result(1, 85)); assertFalse(Tally(60, 54, 65, 54).missing)
        assertFalse(Tally(60, 54, 65, 54).result(1, 85).contains("✓")); assertTrue(Tally(65, 58, 65, 59).missing); assertTrue(Tally(250, 160, 254, null).missing)
        Tally(12, 9, null, null).result(1, 8).let { assertFalse(it.contains("Pronto")); assertTrue(it.contains("confira")) }      // sem total na tela, não garante
    }
}

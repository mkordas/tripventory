package io.tripventory.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.VisitEpisodeDto
import kotlinx.coroutines.launch

private data class SightSeed(val name:String,val country:String,val glyph:String,val color:Long)
private val sightSeeds=listOf(
 SightSeed("Machu Picchu","Peru","⌂",0xFFB77C52), SightSeed("Petra","Jordan","▤",0xFFC47B55),
 SightSeed("Taj Mahal","India","◇",0xFF7DA9C8), SightSeed("Angkor Wat","Cambodia","⌂",0xFFB99A65),
 SightSeed("Colosseum","Italy","◉",0xFFC78A62), SightSeed("Iguazú Falls","Argentina / Brazil","≋",0xFF63A98D),
 SightSeed("Victoria Falls","Zambia / Zimbabwe","≋",0xFF68AFA2), SightSeed("Grand Canyon","United States","⌁",0xFFC58B62),
 SightSeed("Great Wall of China","China","⌁",0xFFB88C68), SightSeed("Sagrada Família","Spain","♜",0xFFBE9870),
 SightSeed("Acropolis","Greece","⌂",0xFFD0A36E), SightSeed("Alhambra","Spain","▦",0xFFC98266),
 SightSeed("Borobudur","Indonesia","◉",0xFFB98D65), SightSeed("Bagan","Myanmar","♜",0xFFC69A70),
 SightSeed("Uluru","Australia","▰",0xFFC47A55), SightSeed("Salar de Uyuni","Bolivia","▱",0xFF91B7C1),
 SightSeed("Milford Sound","New Zealand","⌁",0xFF6D9F9C), SightSeed("Galápagos Islands","Ecuador","◒",0xFF6BA99B),
 SightSeed("Matterhorn","Switzerland","△",0xFF91A9B6), SightSeed("Mount Fitz Roy","Argentina","△",0xFF83A5B0),
 SightSeed("Torres del Paine","Chile","⋀",0xFF79A7A0), SightSeed("Great Barrier Reef","Australia","≋",0xFF59AEB8),
 SightSeed("Antelope Canyon","United States","∿",0xFFC58A65), SightSeed("Zhangjiajie","China","⋀",0xFF78A58A),
 SightSeed("Mont-Saint-Michel","France","♜",0xFF9B9EAA), SightSeed("Louvre Museum","France","◇",0xFFB99A70),
 SightSeed("Eiffel Tower","France","♜",0xFF8DA8B7), SightSeed("Stonehenge","United Kingdom","◯",0xFF9DAB91),
 SightSeed("Pyramids of Giza","Egypt","△",0xFFC7A36F), SightSeed("Hagia Sophia","Türkiye","⌂",0xFFB78D70),
 SightSeed("Venice Grand Canal","Italy","≋",0xFF6CA8B1), SightSeed("Cinque Terre","Italy","⌂",0xFFCE8D75),
 SightSeed("Dolomites","Italy","⋀",0xFF86A9A0), SightSeed("Lofoten Islands","Norway","△",0xFF79A4AD),
 SightSeed("Santorini","Greece","⌂",0xFF76A9C0), SightSeed("Plitvice Lakes","Croatia","≋",0xFF64A994),
 SightSeed("Lake Bled","Slovenia","◒",0xFF77A99A), SightSeed("Serengeti","Tanzania","◒",0xFFB89B66),
 SightSeed("Ngorongoro Crater","Tanzania","◉",0xFF91A77C), SightSeed("Mount Kilimanjaro","Tanzania","△",0xFF8EA8A0),
 SightSeed("Sossusvlei","Namibia","△",0xFFC88B62), SightSeed("Okavango Delta","Botswana","≋",0xFF6CA88D),
 SightSeed("Ha Long Bay","Vietnam","⌁",0xFF65A7B2), SightSeed("Mount Fuji","Japan","△",0xFF9E9FB0),
 SightSeed("Fushimi Inari","Japan","⛩",0xFFBF795E), SightSeed("Banff National Park","Canada","⋀",0xFF79A9A4),
 SightSeed("Yellowstone","United States","♨",0xFFB58B61), SightSeed("Raja Ampat","Indonesia","◒",0xFF55AEB2)
)
private fun normalizeSight(value:String)=value.lowercase().filter { it.isLetterOrDigit() }
private fun flagFor(alpha2:String?):String {
 val code=alpha2?.uppercase()?.takeIf { it.length==2 } ?: return "🏳️"
 return code.map { c -> (0x1F1E6 + c.code - 65).let { cp ->
  val v=cp-0x10000
  charArrayOf((0xD800+(v shr 10)).toChar(),(0xDC00+(v and 0x3FF)).toChar()).concatToString()
 } }.joinToString("")
}

@Composable
internal fun HomeWorldCollections(api:TravelDataApi) {
 val scope=rememberCoroutineScope()
 var countries by remember { mutableStateOf<CountryProgressDto?>(null) }
 var visits by remember { mutableStateOf<List<VisitEpisodeDto>>(emptyList()) }
 var expanded by remember { mutableStateOf(false) }
 LaunchedEffect(api) {
  runCatching { api.countriesProgress() }.onSuccess { countries=it }
  runCatching { api.listVisits() }.onSuccess { visits=it }
 }
 val visitedCountries=countries?.countries.orEmpty().filter { it.visited }.sortedBy { it.name }
 val visitNames=remember(visits) { visits.map { normalizeSight(it.placeName) } }
 val visitedSights=remember(visitNames) { sightSeeds.filter { s -> visitNames.any { it.length>=5 && (it.contains(normalizeSight(s.name)) || normalizeSight(s.name).contains(it)) } } }
 Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
  if(visitedCountries.isNotEmpty()) Card(shape=RoundedCornerShape(22.dp),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surfaceContainerHigh)) {
   Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
     Text("Visited Countries",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)
     Text(visitedCountries.size.toString(),style=MaterialTheme.typography.titleLarge,color=MaterialTheme.colorScheme.primary,fontWeight=FontWeight.Bold)
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(9.dp)) {
     visitedCountries.forEach { country -> Column(horizontalAlignment=Alignment.CenterHorizontally,modifier=Modifier.width(48.dp)) {
      Box(Modifier.size(42.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surface),contentAlignment=Alignment.Center) { Text(flagFor(country.isoAlpha2),style=MaterialTheme.typography.headlineSmall) }
      Text(country.name,style=MaterialTheme.typography.labelSmall,maxLines=1)
     } }
    }
   }
  }
  if(visitedSights.isNotEmpty()) Card(shape=RoundedCornerShape(22.dp),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surfaceContainerHigh)) {
   Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
     Text("Top 1000 Sights",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)
     Text(visitedSights.size.toString()+" / 1000",style=MaterialTheme.typography.titleMedium,color=MaterialTheme.colorScheme.primary,fontWeight=FontWeight.Bold)
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(9.dp)) {
     visitedSights.forEach { sight -> Column(horizontalAlignment=Alignment.CenterHorizontally,modifier=Modifier.width(54.dp)) {
      Box(Modifier.size(48.dp).clip(CircleShape).background(Color(sight.color)),contentAlignment=Alignment.Center) {
       Text(sight.glyph,color=Color.White,style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.Bold)
      }
      Text(sight.name,style=MaterialTheme.typography.labelSmall,maxLines=2)
     } }
    }
    TextButton(onClick={expanded=true},modifier=Modifier.align(Alignment.End)){Text("View all →")}
   }
  }
 }
 if(expanded) AlertDialog(onDismissRequest={expanded=false},title={Text("Visited sights")},text={
  Column(Modifier.heightIn(max=420.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
   visitedSights.forEach { Text(it.glyph+"  "+it.name+" · "+it.country) }
  }
 },confirmButton={TextButton(onClick={expanded=false}){Text("Close")}})
}
